package com.focusbyrj.app.util

import androidx.room.withTransaction
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.data.*
import com.focusbyrj.app.util.backup.MaintenanceGate
import java.util.Calendar
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Credit and receipt acknowledgement are crash-safe; the backup gate covers both stores. */
internal object RewardDelivery {
    private val delivery = Mutex()

    /** Call inside the task transaction so history/reward work survives interruption. */
    suspend fun enqueueTaskChange(app: FocusApplication, task: Task, earnReward: Boolean = false) {
        val dao = app.database.earnedRewardDao()
        if (earnReward) {
            val alreadyRewarded = task.id.toString() in app
                .getSharedPreferences("ayva_action_receipts", android.content.Context.MODE_PRIVATE)
                .getStringSet("rewarded_tasks", emptySet()).orEmpty()
            val xp = when {
                task.isPriority -> 60
                task.type != TaskType.TASK -> 40
                else -> 30
            }
            dao.insert(EarnedReward(kind = "TASK_COMPLETION", sourceId = task.id, period = "completion",
                xp = xp, gold = xp / 2, state = if (alreadyRewarded) "APPLIED" else "PENDING"))
        }
        dao.insert(EarnedReward(kind = "TASK_HISTORY", sourceId = task.id, period = task.updatedAt.toString()))
    }

    suspend fun deliverTaskChanges(app: FocusApplication) {
        try {
            drain(app)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("RewardDelivery", "Task changes saved. History or rewards will retry.", error)
        }
    }

    suspend fun logHabitReminder(
        app: FocusApplication,
        habitId: Long,
        presentedHabit: com.focusbyrj.app.data.Habit? = null,
    ): Pair<com.focusbyrj.app.data.Habit, com.focusbyrj.app.data.HabitLog>? =
        MaintenanceGate.shared {
            val habit = app.habitRepository.getHabitById(habitId) ?: return@shared null
            if (habit.isArchived || habit.isPaused || !habit.isReminderEnabled ||
                (presentedHabit != null && presentedHabit.createdAt != habit.createdAt)
            ) return@shared null
            val log = app.habitRepository.incrementHabitProgress(habitId)
            try {
                drain(app)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Progress is committed and the pending receipt will retry through normal delivery.
                android.util.Log.w("RewardDelivery", "Habit progress saved. Reward delivery deferred.", error)
            }
            habit to log
        }

    suspend fun drain(app: FocusApplication) =
        MaintenanceGate.shared {
            delivery.withLock {
                FocusEconomyManager.ensureInitialized(app)
                val dao = app.database.earnedRewardDao()
                val pending = dao.pending()
                for (reward in pending.filter { it.kind != "TASK_HISTORY" }) {
                    if (reward.kind == "ROUTINE")
                        FocusStatsManager.creditRoutineReceipt(app, reward.id, reward.endAt)
                    FocusEconomyManager.creditReceipt(reward.id, reward.xp, reward.gold,
                        taskCompletion = reward.kind == "TASK_COMPLETION")
                    dao.applied(reward.id)
                }
                for ((sourceId, period) in
                    pending
                        .filter { it.kind == "HABIT_LOG" }
                        .map { it.sourceId to it.period }
                        .distinct()) {
                    dao.compactAppliedLogs(sourceId, period)
                }
                FocusEconomyManager.clearReceiptMarker()
                FocusStatsManager.clearReceiptMarkers(app)
                for (effect in pending.filter { it.kind == "TASK_HISTORY" }) {
                    app.database.withTransaction {
                        CompletedTaskHistoryManager.reconcileTask(app, effect.sourceId,
                            app.database.taskDao().getTaskById(effect.sourceId))
                        dao.removeTaskHistoryEffect(effect.id)
                    }
                }
            }
        }

    suspend fun reconcileRoutines(
        app: FocusApplication,
        now: Long = System.currentTimeMillis(),
        startNewRuns: Boolean = true,
    ): List<String> =
        MaintenanceGate.shared {
            val db = app.database
            val completed = mutableListOf<String>()
            db.withTransaction {
                val schedules =
                    db.scheduleDao().getAllSchedulesSync().associateBy { it.id.toLong() }
                val dao = db.earnedRewardDao()
                for (run in dao.running()) {
                    val current = schedules[run.sourceId]
                    val original =
                        runCatching { ScheduleJson.decode(org.json.JSONObject(run.snapshot)) }
                            .getOrNull()
                    if (current == null || current != original || !current.isEnabled)
                        dao.finishRun(run.id, "CANCELLED")
                    else if (now >= run.endAt) {
                        dao.finishRun(run.id, "PENDING")
                        completed += current.name
                    }
                }
                val at = Calendar.getInstance().apply { timeInMillis = now }
                for (schedule in schedules.values.filter { startNewRuns && it.isActiveAt(at) }) {
                    val window = routineWindow(schedule, at)
                    dao.insert(
                        EarnedReward(
                            kind = "ROUTINE",
                            sourceId = schedule.id.toLong(),
                            period = window.first,
                            xp = 100,
                            gold = 25,
                            state = "RUNNING",
                            snapshot = ScheduleJson.encode(schedule).toString(),
                            endAt = window.second,
                        )
                    )
                }
            }
            drain(app)
            completed
        }

    /**
     * End minute is inclusive in isActiveAt; complete at the next minute, including overnight/DST.
     */
    internal fun routineWindow(schedule: FocusSchedule, at: Calendar): Pair<String, Long> {
        val start =
            (at.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, schedule.startHour)
                set(Calendar.MINUTE, schedule.startMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis > at.timeInMillis) add(Calendar.DAY_OF_YEAR, -1)
            }
        val end =
            (start.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, schedule.endHour)
                set(Calendar.MINUTE, schedule.endMinute)
                if (timeInMillis < start.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
                add(Calendar.MINUTE, 1)
            }
        // A routine's start date identifies the run even if its times are edited that day.
        val day =
            (start.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        return String.format(
            java.util.Locale.US,
            "%04d-%02d-%02d",
            day.get(Calendar.YEAR),
            day.get(Calendar.MONTH) + 1,
            day.get(Calendar.DAY_OF_MONTH),
        ) to end.timeInMillis
    }
}
