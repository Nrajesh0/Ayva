package com.focusbyrj.app.data.bills

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.service.BillReminders
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BillReminderTest {
    @Test fun dueItemsHaveSeparateChannelsPrivateNotificationsAndDoNotRepostAfterDismissal() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val card = Bill(kind = BillKind.CARD, title = "Travel card", lastFour = "0123", bank = "HDFC Bank", cardProduct = "millennia",
            start = LocalDate.parse("2026-12-06"), leads = setOf(2))
        val renewal = Bill(kind = BillKind.SUBSCRIPTION, title = "Spotify", amount = 11_900,
            repeat = BillRepeat.MONTHLY, start = LocalDate.parse("2026-12-07"), leads = setOf(3), service = "spotify")
        BillsStore.save(app, card, null)
        BillsStore.save(app, renewal, null)
        val manager = app.getSystemService(NotificationManager::class.java)
        val now = Instant.parse("2026-12-04T10:00:00Z")
        BillReminders.reconcile(app, now, ZoneOffset.UTC)
        val notices = manager.activeNotifications
        assertEquals(setOf(BillKind.CARD.channel, BillKind.SUBSCRIPTION.channel), notices.map { it.notification.channelId }.toSet())
        notices.forEach {
            assertEquals(Notification.VISIBILITY_PRIVATE, it.notification.visibility)
            assertNotNull(it.notification.publicVersion)
            assertFalse(it.notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Spotify"))
        }
        val cardNotice = notices.single { it.notification.channelId == BillKind.CARD.channel }.notification
        assertNotNull(cardNotice.getLargeIcon())
        assertNotNull(cardNotice.extras.getParcelable(Notification.EXTRA_PICTURE, android.graphics.Bitmap::class.java))
        assertNull(cardNotice.publicVersion.getLargeIcon())
        assertFalse(cardNotice.publicVersion.extras.containsKey(Notification.EXTRA_PICTURE))
        assertFalse(cardNotice.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(card.lastFour))
        manager.cancelAll()
        BillReminders.reconcile(app, now.plusSeconds(45), ZoneOffset.UTC)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun trialAndAutopayUseDifferentAlertsAndEndingStopsTheOpenReminder() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val due = LocalDate.parse("2026-12-07")
        val trial = Bill(kind = BillKind.SUBSCRIPTION, title = "Trial", start = due, repeat = BillRepeat.MONTHLY,
            amount = 11_900, autoPay = true, trialNumber = 0)
        val loan = Bill(kind = BillKind.EMI, title = "Loan", start = due.minusDays(4), repeat = BillRepeat.MONTHLY,
            amount = 500_000, installments = 6, autoPay = true)
        BillsStore.save(app, trial, null)
        BillsStore.save(app, loan, null)
        val manager = app.getSystemService(NotificationManager::class.java)
        val now = Instant.parse("2026-12-04T10:00:00Z")
        BillReminders.reconcile(app, now, ZoneOffset.UTC)
        val titles = manager.activeNotifications.map { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE) }
        assertEquals(setOf("Trial ends in 3 days", "Check EMI autopay"), titles.toSet())

        BillsStore.save(app, trial.copy(endedOn = due.minusDays(3)), trial)
        BillReminders.reconcile(app, now.plusSeconds(60), ZoneOffset.UTC)
        assertEquals(listOf(BillKind.EMI.channel), manager.activeNotifications.map { it.notification.channelId })
    }
}
