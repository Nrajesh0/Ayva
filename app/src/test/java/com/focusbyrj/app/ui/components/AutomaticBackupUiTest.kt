package com.focusbyrj.app.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.*
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.ui.screens.AutomaticBackupsScreen
import com.focusbyrj.app.ui.screens.RecoveryKeyExportDialog
import com.focusbyrj.app.ui.screens.security.RestoreBackupPasswordDialog
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import com.focusbyrj.app.util.AppThemeManager
import com.focusbyrj.app.util.ThemeMode
import com.focusbyrj.app.util.backup.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=Application::class,qualifiers="w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutomaticBackupUiTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val app get()=ApplicationProvider.getApplicationContext<Application>()
    @Before fun setup() { AppThemeManager.init(app);AppThemeManager.setThemeMode(app,ThemeMode.OLED)
        android.provider.Settings.Global.putFloat(app.contentResolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        runCatching {androidx.work.WorkManager.getInstance(app)}.getOrElse {
            androidx.work.WorkManager.initialize(app,androidx.work.Configuration.Builder().build())
        }
    }
    /** IO resumes through Android's main queue, which Robolectric must drain while polling. */
    private fun waitForCondition(timeoutMillis: Long, condition: () -> Boolean) {
        compose.waitUntil(timeoutMillis) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            condition()
        }
    }
    private fun page(fontScale: Float = 1f) {
        compose.setContent { FocusByRjTheme {
            val density = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale)) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "automatic") { composable("automatic") { AutomaticBackupsScreen(nav) } }
            }
        } }
        waitForCondition(10_000) { compose.onAllNodesWithTag("automatic_backup_loaded").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun capture(name:String) {
        compose.runOnIdle {
            val view=compose.activity.window.decorView;val image=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image));File("build/reports/automatic-backups/$name.png").apply{parentFile!!.mkdirs();outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}};image.recycle()
        }
    }
    @Test fun initialSetupClearlySeparatesKeyExportFromHavingABackupAndDisablesUnconfiguredSchedule() {
        page();compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        compose.onNodeWithText("STEP 1 OF 3").assertExists()
        compose.onNodeWithText("Choose where backups go").assertExists()
        compose.onNodeWithText("Last backup: None yet").assertExists()
        compose.onNodeWithText("Save recovery PDF").assertDoesNotExist()
        compose.onNodeWithText("Daily").assertDoesNotExist()
        compose.onNodeWithText("Backup completion").assertDoesNotExist()
        capture("automatic-backup-setup")
        compose.onAllNodesWithText("Automatic backups",substring=false).onFirst().assertExists()
        compose.onNodeWithText("Choose folder").performClick()
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE,
            org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivityForResult.intent.action)
        assertFalse(AutomaticBackupStore(app).config().enabled)
    }
    @Test fun settingsKeepExportAcknowledgementAndValidateRetentionWithoutDeletingExistingFiles() {
        val store=AutomaticBackupStore(app,TestBackupWrapper())
        BackupRecoveryKey.generate().use{store.install(it)}
        store.save(store.config().copy(keyExported=true,keyAcknowledged=true,tree="content://test/tree/folder",keep=7))
        page();compose.waitForIdle();capture("automatic-backup-key-ready")
        compose.onNodeWithText("Advanced options").performScrollTo().performClick()
        compose.onNodeWithTag("automatic_retention").performScrollTo().performClick()
        compose.onNodeWithText("Maximum backups").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("0")
        compose.onNode(hasText("Save") and hasAnyAncestor(isDialog())).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("3")
        compose.onNode(hasText("Save") and hasAnyAncestor(isDialog())).performClick();compose.waitForIdle()
        waitForCondition(5000){store.config().keep==3}
        assertTrue(store.config().keyAcknowledged);assertTrue(store.records().isEmpty())
    }
    @Test fun calendarFrequencyOffersAllFourUnitsAndSavesTheSelectedInterval() {
        page();compose.waitForIdle()
        compose.onNodeWithText("Advanced options").performScrollTo().performClick()
        compose.onNodeWithText("Edit").performScrollTo().performClick()
        compose.onNodeWithText("Months").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("2")
        compose.onNode(hasText("Save") and hasAnyAncestor(isDialog())).performClick();compose.waitForIdle()
        waitForCondition(5000){AutomaticBackupStore(app).config().frequency.unit=="MONTHS"}
        assertEquals(2,AutomaticBackupStore(app).config().frequency.every)
        compose.onNodeWithText("Edit").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("2")
        compose.onNodeWithText("Cancel").performClick()
    }
    @Test fun replacingAKeyCanBeCancelledWithoutChangingTheCredentialOrBackupSetup() {
        val store=AutomaticBackupStore(app,TestBackupWrapper());BackupRecoveryKey.generate().use{store.install(it)}
        val before=app.getSharedPreferences("automatic_full_backups_v1",0).all.toMap()
        page();compose.waitForIdle()
        compose.onNodeWithText("Advanced options").performScrollTo().performClick()
        compose.onNodeWithText("Replace").performScrollTo().performClick()
        compose.onNodeWithText("Create a new backup key?").assertExists()
        compose.onNodeWithText("Cancel").performClick();compose.waitForIdle()
        assertEquals(before,app.getSharedPreferences("automatic_full_backups_v1",0).all)
    }
    @Test fun newlyCreatedKeyPromptOffersExportAndKeepsFailuresVisibleForRetry() {
        var busy by mutableStateOf(false);var error by mutableStateOf<String?>(null);var visible by mutableStateOf(true)
        var selected:String?=null
        compose.setContent{FocusByRjTheme{if(visible)RecoveryKeyExportDialog(busy,error,
            onExportPdf={selected="pdf";busy=true},onExportFile={selected="file"},onDismiss={visible=false})}}
        compose.onNodeWithText("Save your recovery key").assertExists()
        compose.onNodeWithText("Export PDF").performClick();assertEquals("pdf",selected)
        compose.onNodeWithText("Later").assertIsNotEnabled();compose.onNodeWithText("Key file").assertIsNotEnabled()
        compose.runOnIdle{busy=false;error="Destination unavailable. Choose another folder."}
        compose.onNodeWithText("Destination unavailable. Choose another folder.").assertExists()
        compose.onNodeWithText("Key file").performClick();assertEquals("file",selected)
        compose.onNodeWithText("Save your recovery key").assertExists()
        compose.onNodeWithText("Later").performClick();compose.onNodeWithText("Save your recovery key").assertDoesNotExist()
    }
    @Test fun returningFromTheExportPickerRequiresVaultUnlockBeforeAnyKeyIsWritten() {
        val store=AutomaticBackupStore(app,TestBackupWrapper());BackupRecoveryKey.generate().use{store.install(it)}
        val prefs=app.getSharedPreferences(com.focusbyrj.app.data.note.ArchiveVaultSecurity.PREFS_NAME,0)
        prefs.edit().putString(com.focusbyrj.app.data.note.ArchiveVaultSecurity.KEY_STATUS,"enabled").commit()
        com.focusbyrj.app.data.note.ArchiveVaultSecurity.lockVault()
        try {
            page();compose.waitForIdle()
            compose.onNodeWithText("Advanced options").performScrollTo().performClick()
            compose.onNodeWithTag("automatic_recovery_pdf").performScrollTo().performClick()
            val activity=org.robolectric.Shadows.shadowOf(compose.activity)
            val picker=activity.nextStartedActivityForResult
            assertNotNull(picker);assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,picker.intent.action)
            compose.runOnIdle{activity.receiveResult(picker.intent,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.parse("content://unavailable/recovery-key.pdf")))}
            compose.onNodeWithText("Include private notes?").assertExists()
            compose.onNodeWithText("Include and continue").performClick()
            compose.onNodeWithText("Confirm vault PIN").assertExists()
            assertFalse(store.config().keyExported);assertFalse(store.config().enabled)
        } finally {prefs.edit().clear().commit();com.focusbyrj.app.data.note.ArchiveVaultSecurity.lockVault()}
    }
    @Test fun importingADifferentKeyRequiresConfirmationAndCancelPreservesTheCurrentCredential() {
        val store=AutomaticBackupStore(app,TestBackupWrapper());BackupRecoveryKey.generate().use{store.install(it)}
        val before=app.getSharedPreferences("automatic_full_backups_v1",0).all.toMap()
        page();compose.waitForIdle()
        compose.onNodeWithText("Advanced options").performScrollTo().performClick()
        compose.onNodeWithText("Enter key").performScrollTo().performClick()
        BackupRecoveryKey.generate().use {candidate ->
            compose.onNode(hasSetTextAction()).performTextReplacement(candidate.credential())
            compose.onNodeWithText("Use key").performClick()
        }
        compose.onNodeWithText("Use a different backup key?").assertExists()
        assertEquals(before,app.getSharedPreferences("automatic_full_backups_v1",0).all)
        compose.onNodeWithText("Cancel").performClick();compose.waitForIdle()
        assertEquals(before,app.getSharedPreferences("automatic_full_backups_v1",0).all)
    }
    @Test fun restoreDialogAcceptsAnExportedRecoveryKeyAndStillPreservesExactManualPasswords() {
        var visible by mutableStateOf(true);var supplied:String?=null
        BackupRecoveryKey.generate().use {key ->
            compose.setContent{FocusByRjTheme {if(visible)RestoreBackupPasswordDialog(false,{visible=false}){password->supplied=password;visible=false}}}
            compose.onNodeWithText("Recovery file").performClick()
            compose.onNodeWithText("Choose recovery file").assertIsDisplayed()
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
            compose.onNodeWithText("Enter key instead").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement(key.credential().replace("-"," \n"))
            compose.onNodeWithText("Check backup").performClick();compose.waitForIdle()
            assertEquals(key.credential(),supplied)
        }
        supplied=null;visible=true;compose.waitForIdle()
        val password="  Exact manual password  "
        compose.onNode(hasSetTextAction()).performTextReplacement(password)
        compose.onNodeWithText("Check backup").performClick();compose.waitForIdle()
        assertEquals(password,supplied)
    }
    @Test fun revocationNeedsConfirmationAndExplainsExistingArchiveAccess() {
        val store = AutomaticBackupStore(app, TestBackupWrapper())
        BackupRecoveryKey.generate().use { store.install(it) }
        store.authorizeVault(ByteArray(32) { it.toByte() })
        page()
        compose.onNodeWithText("Advanced options").performScrollTo().performClick()
        compose.onNodeWithText("Revoke").performScrollTo().performClick()
        compose.onNodeWithText("Revoke private-note backup access?").assertExists()
        compose.onNodeWithText("Existing backup files will be kept", substring = true).assertExists()
        assertTrue(store.hasVaultAuthorization())
        compose.onNodeWithText("Keep access").performClick()
        assertTrue(store.hasVaultAuthorization())
        compose.onNodeWithText("Revoke").performScrollTo().performClick()
        compose.onNodeWithText("Revoke access").performClick()
        waitForCondition(5000) { !store.hasVaultAuthorization() }
        assertNull(store.staged())
    }

    @Test fun automaticRestoreCanUseThisPhonesKeyWithoutTypingAndDefaultsToSnapshot() {
        var savedKeyRequested = false
        compose.setContent { FocusByRjTheme {
            RestoreBackupPasswordDialog(false, {}, automaticDefault = true, hasSavedKey = true,
                onSavedKey = { savedKeyRequested = true }, onConfirm = { fail("No typed credential is needed") })
        } }
        compose.onNodeWithText("Use the recovery key saved on this phone.").assertExists()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("Other restore options").assertDoesNotExist()
        compose.onNodeWithText("Check backup").performClick()
        assertTrue(savedKeyRequested)
    }

    @Test fun setupShowsOneRecoveryFileActionAndWaitsForExplicitEnable() {
        val store = AutomaticBackupStore(app, TestBackupWrapper())
        BackupRecoveryKey.generate().use { store.install(it) }
        store.save(store.config().copy(tree = "content://test/tree/folder"))
        page()
        compose.onNodeWithText("STEP 2 OF 3").assertExists()
        compose.onNodeWithText("Save recovery file").assertIsEnabled()
        compose.onNodeWithText("Save recovery PDF").assertDoesNotExist()
        capture("automatic-backup-recovery-file")
        compose.runOnIdle { store.save(store.config().copy(keyExported = true)) }
        waitForCondition(5000) { compose.onAllNodesWithText("STEP 3 OF 3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Weekly").performClick()
        // The preference write precedes the main-thread update that clears the busy state.
        val enable = hasText("Turn on automatic backups")
        waitForCondition(5000) {
            store.config().frequency.unit == "WEEKS" &&
                compose.onAllNodes(enable and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(enable).assertIsEnabled()
        assertFalse(store.config().enabled)
        assertFalse(store.config().keyAcknowledged)
        capture("automatic-backup-confirm")
    }

    @Test fun dataRecoveryOffersTheSameVerifiedBackupPicker() {
        val store = AutomaticBackupStore(app, TestBackupWrapper())
        BackupRecoveryKey.generate().use { store.install(it) }
        val config = store.config().copy(tree = "content://test/tree/folder", keyExported = true, keyAcknowledged = true)
        store.save(config)
        val created = System.currentTimeMillis()
        store.records(listOf(ManagedBackup("content://test/selected-backup", "backup.focusbackup",
            config.stream, config.keyId, created, 4096, "a".repeat(64))))
        compose.setContent {
            FocusByRjTheme { com.focusbyrj.app.ui.screens.DataRecoveryScreen(rememberNavController()) }
        }
        waitForCondition(5000) { compose.onAllNodesWithText("Manage backups").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Restore encrypted backup").performClick()
        compose.onNodeWithTag("automatic_restore_$created").assertIsDisplayed()
        compose.onNodeWithText("Choose another file").assertIsDisplayed()
        compose.onNodeWithText("Choose another file").performClick()
        val activity = org.robolectric.Shadows.shadowOf(compose.activity)
        val picker = activity.nextStartedActivityForResult
        compose.runOnIdle { activity.receiveResult(picker.intent, android.app.Activity.RESULT_OK,
            android.content.Intent().setData(android.net.Uri.parse("content://test/external-backup"))) }
        compose.onNodeWithText("Unlock backup").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("Password").performClick()
        compose.onNodeWithText("Backup password").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h800dp-xhdpi") fun primaryActionsRemainReachableOnSmallScreensWithLargeText() {
        val store = AutomaticBackupStore(app, TestBackupWrapper())
        BackupRecoveryKey.generate().use { store.install(it) }
        store.save(store.config().copy(tree = "content://test/tree/folder", keyExported = true, keyAcknowledged = true))
        page(fontScale = 1.6f)
        compose.onNodeWithText("Back up now").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Restore backup").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Custom").performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText("Custom").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals("A large-text schedule label must remain whole", 1, layouts.single().lineCount)
        compose.onNodeWithText("Advanced options").performScrollTo().assertIsDisplayed()
        capture("automatic-backup-large-text")
    }

    @Test fun aKeyInstalledDuringSetupIsAvailableToRestoreWithoutReopeningThePage() {
        val store = AutomaticBackupStore(app, TestBackupWrapper())
        page()
        compose.runOnIdle {
            BackupRecoveryKey.generate().use { store.install(it) }
            store.save(store.config().copy(tree = "content://test/tree/folder", keyExported = true, keyAcknowledged = true))
        }
        waitForCondition(5000) { compose.onAllNodesWithText("Restore backup").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Restore backup").performScrollTo().performClick()
        val activity = org.robolectric.Shadows.shadowOf(compose.activity)
        val picker = activity.nextStartedActivityForResult
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
        compose.runOnIdle { activity.receiveResult(picker.intent, android.app.Activity.RESULT_OK,
            android.content.Intent().setData(android.net.Uri.parse("content://test/selected-backup"))) }
        compose.onNodeWithText("Use the recovery key saved on this phone.").assertExists()
    }

    @Test fun recentBackupSelectionUsesDatesAndFallsBackToARecoveryFileWhenTheSavedKeyIsUnavailable() {
        val store = AutomaticBackupStore(app, TestBackupWrapper())
        BackupRecoveryKey.generate().use { store.install(it) }
        val config = store.config().copy(tree = "content://test/tree/folder", keyExported = true, keyAcknowledged = true)
        store.save(config)
        val created = System.currentTimeMillis()
        store.records(listOf(ManagedBackup("content://test/selected-backup", "RUN-Auto-${config.stream}-${config.keyId}-$created.fixture",
            config.stream, config.keyId, created, 4096, "a".repeat(64))))
        val originalKey = app.getSharedPreferences("automatic_full_backups_v1", 0).getString("wrapped_key", null)
        page()
        // Configuration/ownership loads on IO. Compose idleness alone does not
        // establish that a configured restore control has reached the screen.
        waitForCondition(10_000) { compose.onAllNodesWithText("Restore backup").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Restore backup").performScrollTo().performClick()
        compose.onNodeWithText("Choose backup").assertExists()
        compose.onNodeWithText("Latest", substring = true).assertExists()
        compose.onNodeWithTag("automatic_restore_$created").performClick()
        waitForCondition(10_000) { compose.onAllNodesWithText("Restore not completed").fetchSemanticsNodes().isNotEmpty() }
        assertNull(org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivityForResult)
        compose.onNodeWithText("This backup needs its original recovery file.").assertExists()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Choose recovery file").assertExists()
        compose.onNodeWithText("Use the recovery key saved on this phone.").assertDoesNotExist()
        assertEquals(originalKey, app.getSharedPreferences("automatic_full_backups_v1", 0).getString("wrapped_key", null))
    }

}
