package com.focusbyrj.app.ui.components

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.ui.navigation.settingsDestinations
import com.focusbyrj.app.ui.screens.*
import com.focusbyrj.app.ui.screens.security.RestoreBackupPasswordDialog
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import com.focusbyrj.app.util.*
import com.focusbyrj.app.util.assistant.AssistantPreferences
import com.focusbyrj.app.widget.TodoWidgetProvider
import com.focusbyrj.app.widget.TodoWidgetConfigureActivity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsNavigationRecoveryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var nav: NavHostController

    @Before fun prepare() {
        listOf("focus_prefs", "bubble_prefs", "focus_app_prefs", "runtime_permissions").forEach {
            app.getSharedPreferences(it, 0).edit().clear().commit()
        }
        AppThemeManager.init(app); AppThemeManager.setThemeMode(app, ThemeMode.OLED)
        FocusEconomyManager.init(app)
        android.provider.Settings.Global.putFloat(app.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }
    private fun graph() {
        compose.setContent { FocusByRjTheme {
            nav = rememberNavController()
            NavHost(nav, startDestination = "preferences_hub") {
                settingsDestinations(nav, vaultContent = { Text("Private vault destination") })
                composable("account") { Text("Profile") }
                composable("dashboard") { Text("App boundaries") }
            }
        } }
    }
    private fun search(query: String, result: String) {
        compose.onNodeWithContentDescription("Search settings").performClick()
        compose.onNodeWithTag("settings_search_query").performTextInput(query)
        compose.onNodeWithTag("setting_result_$result").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
    }

    @Test fun backupActivityKeepsFailedAttemptsAndCancelKeepsHistory() {
        val log = com.focusbyrj.app.util.backup.BackupActivityLog
        val failed = log.begin(app, com.focusbyrj.app.util.backup.BackupActivityLog.Operation.AUTOMATIC)
        log.finish(app, failed, com.focusbyrj.app.util.backup.BackupActivityLog.Outcome.RETRY_SCHEDULED)
        val success = log.begin(app, com.focusbyrj.app.util.backup.BackupActivityLog.Operation.AUTOMATIC)
        log.finish(app, success, com.focusbyrj.app.util.backup.BackupActivityLog.Outcome.COMPLETED)
        graph()
        search("Backup activity", "Backup activity")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Retry scheduled", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Completed", substring = true).assertExists()
        compose.onNodeWithText("Clear history").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Retry scheduled", substring = true).assertExists()
        assertEquals(2, log.entries(app).size)
    }

    @Test fun allSevenRootCategoriesHaveWorkingDestinationsAndBackReturnsToSettings() {
        graph()
        val pages = listOf("Appearance" to "settings_appearance", "Focus & behavior" to "settings_focus",
            "Notifications & reminders" to "settings_notifications", "Security & permissions" to "security",
            "Data & recovery" to "settings_data", "Bubble Settings" to "bubble_settings", "Help & about" to "settings_help")
        pages.forEach { (title, route) ->
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.runOnIdle { assertEquals(route, nav.currentDestination?.route) }
            compose.onNodeWithContentDescription("Back").performClick()
            compose.runOnIdle { assertEquals("preferences_hub", nav.currentDestination?.route) }
        }
        compose.onNodeWithText("Subscription").assertDoesNotExist()
        compose.onNodeWithText("Security Vault").assertDoesNotExist()
    }

    @Test fun oldSearchLabelOpensItsNewPageAndKeepsAnExistingLongWaitValue() {
        app.getSharedPreferences("focus_prefs", 0).edit().putInt("soft_lock_duration", 120).commit()
        graph()
        search("Soft Mode Wait Timer", "Soft-block delay")
        compose.onNodeWithText("Soft-block delay").assertIsDisplayed()
        compose.onNodeWithText("120s").assertIsDisplayed()
        compose.runOnIdle { assertEquals("settings_focus", nav.currentDestination?.route) }
        compose.runOnIdle { AssistantPreferences.apply(app, "soft_lock_duration", "int", "80") }
        compose.onNodeWithText("80s").assertIsDisplayed()
    }

    @Test fun aPausedConditionalPracticeSettingIsReachableWithoutTurningAlertsOn() {
        app.getSharedPreferences("bubble_prefs", 0).edit().putBoolean("streak_notification_enabled", false).commit()
        graph()
        search("Practice Alert Time", "Practice Alert Time")
        compose.onNodeWithText("Practice Alert Time").assertIsDisplayed().performClick()
        compose.onNodeWithText("Streak Notification Timing").assertDoesNotExist()
        assertFalse(app.getSharedPreferences("bubble_prefs", 0).getBoolean("streak_notification_enabled", true))
    }

    @Test fun bubbleReminderControlsReflectChatEditsWithoutReopening() {
        app.getSharedPreferences("bubble_prefs", 0).edit().putBoolean("streak_notification_enabled", false).commit()
        compose.setContent { FocusByRjTheme { BubbleSettingsScreen(rememberNavController()) } }
        compose.onNodeWithText("Paused").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { AssistantPreferences.apply(app, "streak_notification_enabled", "boolean", "true") }
        compose.onNodeWithText("Random (9am-8pm)").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { AssistantPreferences.apply(app, "streak_notification_time", "string", "10:30 AM") }
        compose.onNodeWithText("10:30 AM").assertIsDisplayed()
    }

    @Test fun privateVaultShortcutGoesToTheManagerRatherThanGenericSecurity() {
        graph()
        search("Security Vault", "Private notes vault")
        compose.onNodeWithText("Private vault destination").assertIsDisplayed()
        compose.runOnIdle { assertEquals("settings_vault", nav.currentDestination?.route) }
    }

    @Test fun nestedBackupVerificationOpensTheReadOnlyPickerWithoutRestoringData() {
        app.getSharedPreferences("focus_prefs", 0).edit().putString("sentinel", "keep").commit()
        graph()
        search("verify backup", "Verify a backup")
        compose.onNodeWithText("Backup verification").assertIsDisplayed()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("keep", app.getSharedPreferences("focus_prefs", 0).getString("sentinel", null))
    }

    @Test fun restoredDayLongRepeatIntervalIsShownWithoutTruncation() {
        app.getSharedPreferences("focus_prefs", 0).edit().putInt("persistent_reminder_interval",1440).putString("task_notification_style","Floating Bar").commit()
        compose.setContent { MaterialTheme { SettingsScreen(rememberNavController(), SettingsCategory.NOTIFICATIONS) } }
        compose.onNodeWithText("24h").assertIsDisplayed()
        compose.onNodeWithText("Notification + popup").assertIsDisplayed()
        assertEquals("Floating Bar", app.getSharedPreferences("focus_prefs",0).getString("task_notification_style",null))
    }

    @Test fun widgetChooserEditsTheSelectedInstanceRatherThanTheFirstWidget() {
        val manager = AppWidgetManager.getInstance(app)
        val provider = ComponentName(app, TodoWidgetProvider::class.java)
        shadowOf(manager).addInstalledProvider(AppWidgetProviderInfo().apply { this.provider = provider })
        shadowOf(manager).bindAppWidgetId(101, provider)
        shadowOf(manager).bindAppWidgetId(202, provider)
        compose.setContent { MaterialTheme { WidgetsSettingsScreen(rememberNavController()) } }
        compose.onNodeWithText("Tasks widget").performClick()
        compose.onNodeWithText("Edit widget 2").performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(TodoWidgetConfigureActivity::class.java.name, intent.component?.className)
        assertEquals(202, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test fun widgetEditorsRejectUnknownNegativeAndForeignIdsButAcceptDefaultStyle() {
        val manager = AppWidgetManager.getInstance(app)
        val provider = ComponentName(app, TodoWidgetProvider::class.java)
        shadowOf(manager).addInstalledProvider(AppWidgetProviderInfo().apply { this.provider = provider })
        shadowOf(manager).bindAppWidgetId(101, provider)
        fun assertFinishing(activity: Class<out ComponentActivity>, id: Int?, finishing: Boolean) {
            val intent = android.content.Intent(app, activity)
            id?.let { intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, it) }
            val controller = org.robolectric.Robolectric.buildActivity(activity, intent).create()
            try { assertEquals(finishing, controller.get().isFinishing) }
            finally { controller.destroy() }
        }
        val todo = TodoWidgetConfigureActivity::class.java
        val notes = com.focusbyrj.app.widget.NoteWidgetConfigureActivity::class.java
        assertFinishing(todo, -1, true)
        assertFinishing(todo, 999, true)
        assertFinishing(notes, 101, true)
        assertFinishing(todo, 101, false)
        assertFinishing(todo, 0, false)
        assertFinishing(notes, null, false)
    }

    @Test fun defaultWidgetStyleDoesNotSelectAnInstalledInstance() {
        val manager = AppWidgetManager.getInstance(app)
        val provider = ComponentName(app, TodoWidgetProvider::class.java)
        shadowOf(manager).addInstalledProvider(AppWidgetProviderInfo().apply { this.provider = provider })
        shadowOf(manager).bindAppWidgetId(101, provider)
        compose.setContent { MaterialTheme { WidgetsSettingsScreen(rememberNavController()) } }
        compose.onNodeWithText("Tasks widget").performClick()
        compose.onNodeWithText("Default style").performClick()
        assertEquals(0, shadowOf(compose.activity).nextStartedActivity.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test @Config(sdk=[34]) fun replacementRestoreRequiresAnExplicitConfirmationAfterChecking() {
        var checked by mutableStateOf(false)
        var applies = 0
        compose.setContent { FocusByRjTheme {
            if (!checked) RestoreBackupPasswordDialog(false, {}, onConfirm = { checked = true })
            else RestoreReviewDialog(RestoreState(RestorePhase.REVIEW, notes = 2, tasks = 3),
                onModeChange = {}, onConfirm = { applies++ }, onDismiss = { checked = false })
        } }
        compose.onNodeWithText("Backup password").performTextInput("password123")
        compose.onNodeWithText("Check backup").performClick()
        compose.runOnIdle { assertEquals(0, applies) }
        compose.onNodeWithText("Restore this snapshot?").assertIsDisplayed()
        compose.onNodeWithText("2 notes · 3 tasks").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, applies) }
        compose.onNodeWithText("Backup password").performTextInput("password123")
        compose.onNodeWithText("Check backup").performClick()
        compose.onNodeWithText("Restore backup").performClick()
        compose.runOnIdle { assertEquals(1, applies) }
    }

    @Test @Config(sdk=[34]) fun missingPasswordCannotProceedAndImportingCopiesNeedsAnExplicitModeChange() {
        var credential by mutableStateOf<String?>(null)
        var replace by mutableStateOf(true)
        val applied = mutableListOf<Boolean>()
        compose.setContent { FocusByRjTheme {
            if (credential == null) RestoreBackupPasswordDialog(false, {}, onConfirm = { credential = it })
            else RestoreReviewDialog(RestoreState(RestorePhase.REVIEW, replace = replace),
                onModeChange = { replace = it }, onConfirm = { applied += replace }, onDismiss = {})
        } }
        compose.onNodeWithText("Check backup").assertIsNotEnabled()
        compose.onNodeWithText("Backup password").performTextInput("password123")
        compose.onNodeWithText("Check backup").performClick()
        compose.runOnIdle { assertEquals("password123", credential); assertTrue(applied.isEmpty()) }
        compose.onNodeWithText("Restore backup").assertIsDisplayed()
        compose.onNodeWithText("Other restore options").performClick()
        compose.onNodeWithText("Add as copies").performClick()
        compose.onNodeWithText("Adds copies of records and applies settings from the backup.").assertExists()
        compose.runOnIdle { assertTrue(applied.isEmpty()) }
        compose.onNodeWithText("Import copies").performClick()
        compose.runOnIdle { assertEquals(listOf(false), applied) }
    }

    @Test fun aNonAlignedTemporaryUnlockValueStopsAtTheMaximum() {
        app.getSharedPreferences("focus_prefs", 0).edit().putInt("soft_unlock_duration", 59).commit()
        compose.setContent { FocusByRjTheme { SettingsScreen(rememberNavController(), SettingsCategory.FOCUS) } }
        compose.onNodeWithText("59m").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Increase")[1].performClick()
        compose.onNodeWithText("60m").assertIsDisplayed()
        assertEquals(60, app.getSharedPreferences("focus_prefs", 0).getInt("soft_unlock_duration", -1))
    }

    @Test fun screenshotToggleCannotClearSensitiveScreenProtection() {
        app.getSharedPreferences("focus_prefs", 0).edit().putBoolean("secure_recents", true).commit()
        compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        compose.setContent { FocusByRjTheme { SecurityScreen(rememberNavController()) } }
        compose.onNode(isToggleable()).performClick()
        compose.runOnIdle {
            assertFalse(app.getSharedPreferences("focus_prefs", 0).getBoolean("secure_recents", true))
            assertTrue(compose.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
    }

    @Test fun notesWidgetHasAnIndependentConfigurationDestination() {
        compose.setContent { FocusByRjTheme { WidgetsSettingsScreen(rememberNavController()) } }
        compose.onNodeWithText("Notes widget").performClick()
        compose.onNodeWithText("Default style").performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(com.focusbyrj.app.widget.NoteWidgetConfigureActivity::class.java.name, intent.component?.className)
        assertEquals(0, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test
    @Config(sdk=[34])
    fun securityExposesNotificationsAndExactAlarmAccess() {
        compose.setContent { MaterialTheme { SecurityScreen(rememberNavController()) } }
        compose.onNodeWithText("Notifications").assertIsDisplayed()
        compose.onNodeWithText("Alarms & reminders").assertIsDisplayed()
        compose.onNodeWithText("Notifications").performClick()
        val request = shadowOf(compose.activity).nextStartedActivity
        assertEquals("android.content.pm.action.REQUEST_PERMISSIONS", request.action)
        assertArrayEquals(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
            request.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"))
    }
}
