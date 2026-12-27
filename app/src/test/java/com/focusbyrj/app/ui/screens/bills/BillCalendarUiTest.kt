package com.focusbyrj.app.ui.screens.bills

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import com.focusbyrj.app.util.AppThemeManager
import com.focusbyrj.app.util.ThemeMode
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rIN-w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BillCalendarUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun calendarShowsRealPaymentsFiltersDaysAndPagesAcrossYears() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AppThemeManager.init(app)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        AppThemeManager.setThemeMode(app, ThemeMode.LIGHT)
        val today = LocalDate.of(2026, 12, 17)
        fun plan(id: String, day: Int, price: Long) {
            val due = today.withDayOfMonth(day)
            val bill = Bill(kind = BillKind.SUBSCRIPTION, title = SubscriptionCatalog.find(id)!!.name, service = id,
                repeat = BillRepeat.MONTHLY, start = due, amount = price,
                completions = if (day < 17) listOf(BillCompletion(0, due, due, price)) else emptyList())
            BillsStore.save(app, bill, null)
        }
        plan("youtube", 2, 14900)
        plan("google_one", 6, 13000)
        plan("spotify", 18, 11900)
        plan("apple_music", 21, 9900)
        plan("dropbox", 24, 69900)
        plan("netflix", 28, 19900)
        lateinit var view: android.view.View
        compose.setContent {
            view = LocalView.current
            FocusByRjTheme {
                Surface { BillsScreen({ _, _ -> }, {}, {}, {}, {}, today) }
            }
        }
        fun waitFor(label: String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("₹1,116.00")
        compose.waitForIdle()
        fun capture(filename: String) = compose.runOnIdle {
            val root = view.rootView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            File("build/test-results/testDebugUnitTest/$filename.png").apply {
                parentFile!!.mkdirs()
                outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            bitmap.recycle()
        }
        capture("bills-calendar")
        compose.onNodeWithText("By date").performClick()
        compose.onNodeWithText("By amount").performClick()
        compose.onNodeWithContentDescription("18 December 2026", substring = true).performClick()
        waitFor("Show full month")
        compose.onNodeWithText("Spotify").assertExists()
        compose.onNodeWithText("Show full month").performClick()
        compose.onNodeWithContentDescription("Next month").performClick()
        waitFor("January")
        compose.onNodeWithText("Back to this month").performClick()
        waitFor("December")

        compose.runOnIdle { AppThemeManager.setThemeMode(app, ThemeMode.OLED) }
        compose.onNodeWithText("4 unpaid", substring = true).assertIsDisplayed()
        capture("bills-oled")
        compose.onNodeWithContentDescription("18 December 2026", substring = true).performClick()
        waitFor("Show full month")
        compose.onNodeWithTag("bill-month-pages").performTouchInput { swipeLeft() }
        waitFor("January")
        waitFor("₹1,395.00")
        compose.onNodeWithText("Show full month").assertDoesNotExist()
        compose.onNodeWithText("6 unpaid", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("bill-month-pages").performTouchInput { swipeRight() }
        waitFor("December")
        waitFor("₹1,116.00")
        compose.onNodeWithText("Back to this month").assertDoesNotExist()
        compose.onNodeWithTag("bills-list").performScrollToNode(hasText("EMIs & loans"))
        compose.onNodeWithText("Manage bills").assertIsDisplayed()
        compose.onNodeWithText("Subscriptions").assertHasClickAction()
        capture("bills-agenda")
        compose.runOnIdle { AppThemeManager.setThemeMode(app, ThemeMode.LIGHT) }
        compose.waitForIdle()
        capture("bills-agenda-light")
    }
}
