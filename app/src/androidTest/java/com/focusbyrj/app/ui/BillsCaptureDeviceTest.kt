package com.focusbyrj.app.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.focusbyrj.app.MainActivity
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.util.AppThemeManager
import com.focusbyrj.app.util.ThemeMode
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BillsCaptureDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun captureBillsOnFreshEmulator() {
        prepareKeyboard()
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(BillsStore.snapshot(app).isEmpty())
        val prefs = app.getSharedPreferences("focus_app_prefs", 0)
        val oldTab = prefs.getString("default_start_tab", null)
        val oldOnboarding = prefs.all["has_seen_permission_onboarding"] as? Boolean
        val oldTheme = AppThemeManager.themeModeFlow.value
        val today = LocalDate.now()
        val names = listOf("youtube","google_one","spotify","apple_music","dropbox","netflix")
        val dates = listOf(2, 6, 12, 18, 23, 28)
        val amounts = listOf(14900L,13000L,11900L,9900L,69900L,19900L)
        val scheduled = names.mapIndexed { index, id ->
            val day = if (today.dayOfMonth in 10..27 && index >= 2)
                (today.dayOfMonth + index - 1).coerceAtMost(today.lengthOfMonth()) else dates[index]
            val date = today.withDayOfMonth(day)
            val price = amounts[index]
            Bill(kind = BillKind.SUBSCRIPTION, title = SubscriptionCatalog.find(id)!!.name, service = id,
                repeat = BillRepeat.MONTHLY, start = date, amount = price,
                completions = if (date < today) listOf(BillCompletion(0, date, date, price)) else emptyList())
        }
        try {
            scheduled.forEach { BillsStore.save(app, it, null) }
            AppThemeManager.setThemeMode(app, ThemeMode.LIGHT)
            prefs.edit().putBoolean("has_seen_permission_onboarding", true).putString("default_start_tab", "bills").commit()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun capture(name: String) {
                    compose.waitForIdle()
                    Thread.sleep(800)
                    // Render the fixture's own view tree. Bills intentionally protects system screenshots.
                    check(BillsStore.snapshot(app).toSet() == scheduled.toSet())
                    scenario.onActivity { activity ->
                        val view = activity.window.decorView
                        val frame = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                        view.draw(android.graphics.Canvas(frame))
                        java.io.File(app.getExternalFilesDir(null), "bills-$name.png").outputStream().use { out ->
                            frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                        }
                        frame.recycle()
                    }
                }
                compose.waitUntil(25_000) {
                    compose.onAllNodesWithText("Remaining this month").fetchSemanticsNodes().isNotEmpty()
                }
                capture("light")
                AppThemeManager.setThemeMode(app, ThemeMode.DARK)
                capture("dark")
                AppThemeManager.setThemeMode(app, ThemeMode.LIGHT)
                compose.waitForIdle()
                compose.onNodeWithContentDescription("Next month").performClick()
                capture("next-month")
                compose.onNodeWithText("By date").performScrollTo().performClick()

                compose.onNodeWithText("By amount").performClick()
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Dropbox"))
                compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
                capture("upcoming")
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Dropbox"))
                compose.onNodeWithText("Dropbox").performClick()
                capture("detail")
            }
        } finally {
            AppThemeManager.setThemeMode(app, oldTheme)
            val editor = prefs.edit().putString("default_start_tab", oldTab)
            if (oldOnboarding == null) editor.remove("has_seen_permission_onboarding")
            else editor.putBoolean("has_seen_permission_onboarding", oldOnboarding)
            editor.commit()
            scheduled.forEach { if (it in BillsStore.snapshot(app)) BillsStore.remove(app, it) }
        }
    }
}
