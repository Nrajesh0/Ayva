package com.focusbyrj.app.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.focusbyrj.app.MainActivity
import com.focusbyrj.app.R
import com.focusbyrj.app.data.bills.Bill
import com.focusbyrj.app.data.bills.BillKind
import com.focusbyrj.app.data.bills.BillOccurrence
import com.focusbyrj.app.data.bills.BillRepeat
import com.focusbyrj.app.data.bills.BillsStore
import com.focusbyrj.app.data.bills.CardArts
import com.focusbyrj.app.data.bills.SubscriptionCatalog
import com.focusbyrj.app.data.bills.billMoney
import com.focusbyrj.app.data.bills.cardReminderImage
import com.focusbyrj.app.util.ReminderPrivacy
import com.focusbyrj.app.util.backup.MaintenanceGate
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object BillReminders {
    private const val GROUP = "ayva_bills"
    private const val TAG = "bill/"
    private const val NOTIFICATION = 1
    private const val WAKE = "bill_alarm"
    internal const val DONE = "bill_done"
    internal const val SNOOZE = "bill_snooze"
    private val mutex = Mutex()
    private val channels = BillKind.entries.mapTo(hashSetOf()) { it.channel }

    private data class Trigger(val occurrence: BillOccurrence, val at: Long, val stamp: String)

    fun enqueue(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "bills_reconcile", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<BillsReminderWorker>().build(),
        )
    }

    fun start(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "bills_alarm_repair", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BillsReminderWorker>(1, TimeUnit.HOURS).build(),
        )
        enqueue(context)
    }

    fun afterRestore(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.channelId in channels }
            .forEach { manager.cancel(it.tag, it.id) }
        val prefs = context.getSharedPreferences("bills_alarm_state", Context.MODE_PRIVATE)
        val remove = prefs.edit()
        prefs.all.keys.filter { it.startsWith("snooze/") }.forEach(remove::remove)
        remove.apply()
        enqueue(context)
    }

    fun initializeChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(BillKind.entries.map { kind ->
            NotificationChannel(kind.channel, when (kind) {
                BillKind.CARD -> "Card due dates"
                BillKind.SUBSCRIPTION -> "Subscription renewals"
                BillKind.BILL -> "Other bills"
                BillKind.EMI -> "EMI installments"
            }, NotificationManager.IMPORTANCE_DEFAULT)
        })
    }

    suspend fun reconcile(context: Context, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) = MaintenanceGate.shared {
        mutex.withLock {
            val items = BillsStore.snapshot(context)
            val active = items.filter { !it.ended && !it.paused && !it.archived && it.leads.isNotEmpty() }
            val byId = active.associateBy { it.id }
            val prefs = context.getSharedPreferences("bills_alarm_state", Context.MODE_PRIVATE)
            val manager = context.getSystemService(NotificationManager::class.java)
            val alarm = context.getSystemService(AlarmManager::class.java)
            val today = now.atZone(zone).toLocalDate()
            val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val currentMillis = now.toEpochMilli()
            val state = prefs.all

            fun live(key: String): BillOccurrence? {
                val parts = key.split('/')
                val bill = byId[parts.getOrNull(0)] ?: return null
                val index = parts.getOrNull(1)?.toIntOrNull() ?: return null
                if (bill.completions.any { it.number == index }) return null
                return bill.occurrence(index)?.takeIf { it.due.toString() == parts.getOrNull(2) }
            }

            manager.activeNotifications.filter { it.notification.channelId in channels && it.tag?.startsWith(TAG) == true }
                .filter { live(it.tag.removePrefix(TAG)) == null }
                .forEach { manager.cancel(it.tag, it.id) }

            var next: Long? = null
            fun consider(trigger: Trigger, ready: MutableList<Trigger>, earliest: Long) {
                when {
                    trigger.at > currentMillis -> next = minOf(next ?: trigger.at, trigger.at)
                    trigger.at >= earliest && state[trigger.stamp] != trigger.at -> ready += trigger
                }
            }

            val ready = mutableListOf<Trigger>()
            for (bill in active) {
                val horizon = today.plusDays(61)
                bill.openThrough(horizon, today.minusDays(if (bill.autoPay) 1 else 0)).forEach { occurrence ->
                    occurrence.alerts().forEach { (lead, time) ->
                        val at = time.atZone(zone).toInstant().toEpochMilli()
                        consider(Trigger(occurrence, at, "sent/${occurrence.key}/$lead"), ready, midnight)
                    }
                }
                // Long intervals can have a first alert beyond the search window.
                bill.next(horizon.plusDays(1))?.let { occurrence ->
                    occurrence.alerts().minOfOrNull { (_, time) -> time.atZone(zone).toInstant().toEpochMilli() }
                        ?.takeIf { it > currentMillis }?.let { next = minOf(next ?: it, it) }
                }
            }
            val edits = prefs.edit()
            state.forEach { (key, raw) ->
                val at = raw as? Long ?: return@forEach
                when {
                    key.startsWith("snooze/") -> {
                        val occurrence = live(key.removePrefix("snooze/"))
                        if (occurrence == null || at < currentMillis - TimeUnit.DAYS.toMillis(1)) edits.remove(key)
                        else consider(Trigger(occurrence, at, "sent/$key"), ready, currentMillis - TimeUnit.DAYS.toMillis(1))
                    }
                    key.startsWith("sent/") && at < currentMillis - TimeUnit.DAYS.toMillis(7) -> edits.remove(key)
                }
            }
            initializeChannels(context)
            ready.groupBy { it.occurrence.key }.values.forEach { triggers ->
                val latest = triggers.maxBy { it.at }
                if (show(context, manager, latest.occurrence, today)) {
                    triggers.forEach { trigger ->
                        edits.putLong(trigger.stamp, trigger.at)
                        if (trigger.stamp.startsWith("sent/snooze/")) edits.remove(trigger.stamp.removePrefix("sent/"))
                    }
                }
            }
            check(edits.commit()) { "Could not save bill reminder state." }

            val pending = wakeIntent(context, PendingIntent.FLAG_UPDATE_CURRENT) ?: return@withLock
            val at = next
            if (at == null) alarm.cancel(pending)
            else if (alarm.canScheduleExactAlarms()) {
                try { alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
                catch (_: SecurityException) { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
            } else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    suspend fun action(context: Context, intent: Intent) = MaintenanceGate.shared {
        val path = intent.data?.pathSegments.orEmpty()
        if (path.size != 3) return@shared
        val number = path[1].toIntOrNull() ?: return@shared
        val due = runCatching { LocalDate.parse(path[2]) }.getOrNull() ?: return@shared
        val occurrence = BillsStore.findOpen(context, path[0], number, due) ?: return@shared
        if (occurrence.bill.leads.isEmpty()) return@shared
        val zone = ZoneId.systemDefault()
        val now = Instant.now().atZone(zone)
        when (intent.action) {
            DONE -> {
                if (occurrence.bill.kind == BillKind.SUBSCRIPTION || occurrence.bill.autoPay) return@shared
                BillsStore.complete(context, path[0], number, due, now.toLocalDate())
            }
            SNOOZE -> saveSnooze(context, occurrence)
            else -> return@shared
        }
        context.getSystemService(NotificationManager::class.java).cancel(TAG + occurrence.key, NOTIFICATION)
        enqueue(context)
    }

    fun snoozeUntil(): java.time.ZonedDateTime {
        val now = java.time.ZonedDateTime.now()
        val candidate = if (now.toLocalTime().isBefore(LocalTime.of(18, 30)))
            now.toLocalDate().atTime(19, 0).atZone(now.zone) else now.plusHours(1)
        return when {
            candidate.toLocalTime() >= LocalTime.of(21, 0) -> candidate.toLocalDate().plusDays(1).atTime(9, 0).atZone(now.zone)
            candidate.toLocalTime() < LocalTime.of(8, 0) -> candidate.toLocalDate().atTime(9, 0).atZone(now.zone)
            else -> candidate
        }
    }

    suspend fun snooze(context: Context, item: BillOccurrence): Boolean = MaintenanceGate.shared {
        val occurrence = BillsStore.findOpen(context, item.bill.id, item.number, item.due) ?: return@shared false
        if (occurrence.bill.leads.isEmpty()) return@shared false
        saveSnooze(context, occurrence)
        context.getSystemService(NotificationManager::class.java).cancel(TAG + occurrence.key, NOTIFICATION)
        enqueue(context)
        true
    }

    private fun saveSnooze(context: Context, item: BillOccurrence) {
        check(context.getSharedPreferences("bills_alarm_state", 0).edit()
            .putLong("snooze/${item.key}", snoozeUntil().toInstant().toEpochMilli()).commit())
    }

    private fun wakeIntent(context: Context, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 0, Intent(context, BillReminderReceiver::class.java).setAction(WAKE),
            flags or PendingIntent.FLAG_IMMUTABLE)

    fun notificationsBlocked(context: Context, kind: BillKind): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return !manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(kind.channel)?.importance == NotificationManager.IMPORTANCE_NONE
    }

    fun nextAlert(context: Context, bill: Bill, now: java.time.ZonedDateTime): java.time.ZonedDateTime? {
        if (bill.paused || bill.archived || bill.ended || bill.leads.isEmpty()) return null
        val today = now.toLocalDate()
        val horizon = today.plusDays(61)
        val prefs = context.getSharedPreferences("bills_alarm_state", Context.MODE_PRIVATE)
        val events = bill.openThrough(horizon, today.minusDays(1)) + sequenceOf(bill.next(horizon.plusDays(1))).filterNotNull()
        return events.flatMap { occurrence ->
            val dates = occurrence.alerts().map { (_, time) -> time.atZone(now.zone) }
            val snoozed = prefs.getLong("snooze/${occurrence.key}", 0)
            if (snoozed == 0L) dates else dates + Instant.ofEpochMilli(snoozed).atZone(now.zone)
        }.filter { it.isAfter(now) }.minOrNull()
    }

    private fun show(context: Context, manager: NotificationManager, item: BillOccurrence, today: LocalDate): Boolean {
        val bill = item.bill
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(bill.kind.channel)?.importance == NotificationManager.IMPORTANCE_NONE)
            return false
        val days = ChronoUnit.DAYS.between(today, item.due)
        val date = when (days) {
            0L -> "today"
            1L -> "tomorrow"
            else -> if (days < 0) "overdue" else "in $days days"
        }
        val headline = when {
            item.isTrial -> when (days) {
                0L -> "Trial ends today"
                1L -> "Trial ends tomorrow"
                else -> if (days < 0) "Trial ended" else "Trial ends in $days days"
            }
            bill.autoPay && days < 0 -> if (bill.kind == BillKind.EMI) "Check EMI autopay" else "Check renewal autopay"
            else -> when (bill.kind) {
            BillKind.CARD -> if (days < 0) "Card payment overdue" else "Card due $date"
            BillKind.SUBSCRIPTION -> if (days < 0) "Renewal date passed" else "Renewal $date"
            BillKind.BILL -> if (days < 0) "Bill overdue" else "Bill due $date"
                BillKind.EMI -> if (days < 0) "EMI overdue" else "EMI due $date"
            }
        }
        val period = if (bill.kind == BillKind.SUBSCRIPTION) when (bill.repeat) {
            BillRepeat.WEEKLY -> "/week"
            BillRepeat.MONTHLY -> "/month"
            BillRepeat.YEARLY -> "/year"
            BillRepeat.ONCE -> ""
        } else ""
        val suffix = item.amount?.let {
            val price = billMoney(it, bill.currency) + period
            if (item.isTrial) " · $price after trial" else " · $price"
        }.orEmpty()
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setData(Uri.parse("ayva-bills://open/${bill.id}"))
            .putExtra("navigate_to", "bills/item/${bill.id}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun pending(action: String) = PendingIntent.getBroadcast(context, 0,
            Intent(context, BillReminderReceiver::class.java).setAction(action)
                .setData(Uri.parse("ayva-bills://action/${item.key}")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val icon = when (bill.kind) {
            BillKind.CARD -> R.drawable.ic_bills_card
            BillKind.SUBSCRIPTION -> R.drawable.ic_bills_renew
            BillKind.BILL -> R.drawable.ic_bills_receipt
            BillKind.EMI -> R.drawable.ic_bills_installment
        }
        val tint = when (bill.kind) {
            BillKind.CARD -> 0xff6b8ea8
            BillKind.SUBSCRIPTION -> 0xff6e9987
            BillKind.BILL -> 0xffba976b
            BillKind.EMI -> 0xff9688a6
        }.toInt()
        val builder = NotificationCompat.Builder(context, bill.kind.channel)
            .setSmallIcon(icon).setColor(tint).setContentTitle(headline)
            .setContentText(bill.title + suffix).setShowWhen(false).setOnlyAlertOnce(true)
            .setContentIntent(open).setAutoCancel(true).setGroup(GROUP)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
        if (bill.kind == BillKind.CARD) {
            try {
                val art = CardArts.resolve(bill)
                builder.setLargeIcon(cardReminderImage(art, thumbnail = true))
                builder.setStyle(NotificationCompat.BigPictureStyle()
                    .bigPicture(cardReminderImage(art, thumbnail = false))
                    .setSummaryText(bill.title))
            } catch (_: Exception) {
                android.util.Log.w("BillReminders", "Could not draw card reminder artwork")
            }
        }
        if (bill.kind == BillKind.SUBSCRIPTION) {
            val brand = SubscriptionCatalog.find(bill.service)?.icon
            if (brand != null) androidx.appcompat.content.res.AppCompatResources.getDrawable(context, brand)?.let { builder.setLargeIcon(it.toBitmap(96, 96)) }
        }
        if (bill.autoPay && !item.isTrial) {
            builder.addAction(0, "Check payment", open)
        } else if (bill.kind == BillKind.SUBSCRIPTION) {
            builder.addAction(0, if (item.isTrial) "Review trial" else "Review renewal", open)
        } else if (bill.kind == BillKind.EMI) {
            builder.addAction(0, "Record installment", open)
        } else {
            builder.addAction(NotificationCompat.Action.Builder(0, "Mark paid", pending(DONE))
                .setAuthenticationRequired(true).build())
        }
        builder.addAction(0, "Snooze", pending(SNOOZE))
        ReminderPrivacy.configure(builder, context, bill.kind.channel)
        return try {
            manager.notify(TAG + item.key, NOTIFICATION, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

class BillReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action != BillReminders.DONE && intent.action != BillReminders.SNOOZE) {
            BillReminders.enqueue(app)
            return
        }
        val pending = goAsync()
        scope.launch {
            try { BillReminders.action(app, intent) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("BillReminders", "Bill reminder action could not complete", error) }
            finally { pending.finish() }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

class BillsReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        BillReminders.reconcile(applicationContext)
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Result.retry()
    }
}
