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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BillReminderTest {
    @Test fun dueItemsHaveSeparateChannelsPrivateNotificationsAndDoNotRepostAfterDismissal() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val card = Bill(kind = BillKind.CARD, title = "Travel card", lastFour = "0123",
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
        manager.cancelAll()
        BillReminders.reconcile(app, now.plusSeconds(45), ZoneOffset.UTC)
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
