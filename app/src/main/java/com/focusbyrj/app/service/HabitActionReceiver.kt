/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.core.app.NotificationCompat
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.R
import com.focusbyrj.app.data.HabitType
import com.focusbyrj.app.util.HabitAlarmScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class HabitActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INCREMENT_HABIT = "com.focusbyrj.app.ACTION_INCREMENT_HABIT"
        const val ACTION_SNOOZE_HABIT = "com.focusbyrj.app.ACTION_SNOOZE_HABIT"
        const val ACTION_DISMISS_HABIT = "com.focusbyrj.app.ACTION_DISMISS_HABIT"

        const val EXTRA_HABIT_ID = "extra_habit_id"
        private val loggingHabits = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (com.focusbyrj.app.util.backup.MaintenanceGate.isBusy ||
            com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired) {
            android.widget.Toast.makeText(context, "Data maintenance is in progress. Please try again shortly.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val habitId = intent.getLongExtra(EXTRA_HABIT_ID, -1L)
        if (habitId == -1L) return
        val isLogging = intent.action == ACTION_INCREMENT_HABIT
        if (isLogging && !loggingHabits.add(habitId)) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Ensure floating overlay is dismissed when notification action is clicked
                HabitFloatingOverlayManager.dismissHabit(habitId)

                val app = appContext as? FocusApplication ?: return@launch
                val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                when (intent.action) {
                    ACTION_INCREMENT_HABIT -> {
                        val saved = com.focusbyrj.app.util.RewardDelivery.logHabitReminder(app, habitId)
                        if (saved == null) {
                            HabitAlarmScheduler.cancelHabitReminder(appContext, habitId)
                            com.focusbyrj.app.util.HabitNotifications.cancel(notificationManager, habitId)
                            cleanUpHabitSummary(notificationManager)
                            return@launch
                        }
                        val (habit, updatedLog) = saved
                        val completed = updatedLog.completedCount
                        val target = updatedLog.targetCount.takeIf { it > 0 } ?: habit.targetPerDay
                        val isGoalMet = completed >= target
                        val feedbackTitle = if (isGoalMet) {
                            "${habit.iconEmoji} Daily goal achieved"
                        } else {
                            "${habit.iconEmoji} Progress logged"
                        }

                        val feedbackText = if (habit.type == HabitType.INTERVAL_WINDOW) {
                            "$completed of $target completed today • Great rhythm!"
                        } else {
                            "Completed for today! Streak continued 🔥"
                        }

                        // Update existing notification to visually reward user
                        val updatedNotification = NotificationCompat.Builder(appContext, HabitReceiver.CHANNEL_ID)
                            .also { com.focusbyrj.app.util.ReminderPrivacy.configure(it, appContext, HabitReceiver.CHANNEL_ID) }
                            .setSmallIcon(R.drawable.ic_app_logo)
                            .setContentTitle(feedbackTitle)
                            .setContentText(feedbackText)
                            .setProgress(target, completed, false)
                            .setPriority(NotificationCompat.PRIORITY_LOW)
                            .setAutoCancel(true)
                            .setTimeoutAfter(4000L) // Auto dismiss after 4 seconds
                            .apply {
                                try {
                                    color = Color.parseColor(habit.colorHex)
                                } catch (_: Exception) {}
                            }
                            .build()

                        com.focusbyrj.app.util.HabitNotifications.post(appContext, notificationManager, habitId, updatedNotification)

                        // Reschedule next reminder for interval habit or next day if goal is completed
                        HabitAlarmScheduler.scheduleHabitReminder(
                            appContext,
                            habit,
                            updatedLog.lastCompletedTimestamp,
                            isGoalCompletedToday = isGoalMet
                        )
                    }

                    ACTION_SNOOZE_HABIT -> {
                        com.focusbyrj.app.util.HabitNotifications.cancel(notificationManager, habitId)
                        cleanUpHabitSummary(notificationManager)
                        val habit = app.habitRepository.getHabitById(habitId)
                        if (habit == null || habit.isArchived || habit.isPaused || !habit.isReminderEnabled) {
                            HabitAlarmScheduler.cancelHabitReminder(appContext, habitId)
                            return@launch
                        }
                        HabitAlarmScheduler.snoozeHabit(appContext, habitId, 30)
                    }

                    ACTION_DISMISS_HABIT -> {
                        com.focusbyrj.app.util.HabitNotifications.cancel(notificationManager, habitId)
                        cleanUpHabitSummary(notificationManager)
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("HabitActionReceiver", "Habit action failed", error)
                if (intent.action == ACTION_INCREMENT_HABIT) kotlinx.coroutines.withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(appContext, "Could not log habit progress. Check the habit and try again.", android.widget.Toast.LENGTH_SHORT).show()
                }
            } finally {
                if (isLogging) loggingHabits.remove(habitId)
                pendingResult?.finish()
            }
        }
    }

    private fun cleanUpHabitSummary(notificationManager: NotificationManager) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            val activeNotifs = notificationManager.activeNotifications ?: emptyArray()
            val activeHabits = activeNotifs.filter {
                it.id != HabitReceiver.HABITS_SUMMARY_ID &&
                it.notification.group == HabitReceiver.HABITS_GROUP_KEY
            }
            if (activeHabits.size < 2) {
                notificationManager.cancel(HabitReceiver.HABITS_SUMMARY_ID)
            }
        } else {
            notificationManager.cancel(HabitReceiver.HABITS_SUMMARY_ID)
        }
    }
}
