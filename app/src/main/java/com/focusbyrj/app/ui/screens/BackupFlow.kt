package com.focusbyrj.app.ui.screens

import com.focusbyrj.app.ui.theme.findActivity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.focusbyrj.app.data.note.ArchiveVaultSecurity
import com.focusbyrj.app.ui.screens.notes.ArchiveVaultUnlockDialog
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.focusbyrj.app.ui.screens.security.ConfigureRestoredVaultPinDialog
import com.focusbyrj.app.ui.screens.security.ExportBackupPasswordDialog
import com.focusbyrj.app.ui.screens.security.RestoreBackupPasswordDialog
import com.focusbyrj.app.util.backup.BackupRestoreManager
import com.focusbyrj.app.util.backup.ManagedBackup

internal data class BackupActions(val export: () -> Unit, val restore: () -> Unit, val busy: Boolean)

/** The only UI owner of full encrypted export/restore; all other entry points navigate here. */
@Composable
internal fun BackupFlow(
    onRestored: () -> Unit = {},
    automaticRestore: Boolean = false,
    recentBackups: List<ManagedBackup> = emptyList(),
    content: @Composable (BackupActions) -> Unit,
) {
    val context = LocalContext.current
    // Backup & Restore State
    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var showRestorePasswordDialog by rememberSaveable { mutableStateOf(false) }
    val restore: RestoreBackupViewModel = viewModel()
    val restoreState by restore.state.collectAsStateWithLifecycle()
    val isRestoring = restoreState.phase in setOf(RestorePhase.CHECKING, RestorePhase.APPLYING)
    var restoreAutomaticHint by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var showBackupPicker by rememberSaveable { mutableStateOf(false) }
    val backupRevision by com.focusbyrj.app.util.backup.AutomaticBackupStore.revision.collectAsStateWithLifecycle()
    val hasSavedRecoveryKey = remember(backupRevision) { com.focusbyrj.app.util.backup.AutomaticBackupStore(context).hasKey() }
    var requireRecoveryFile by rememberSaveable { mutableStateOf(false) }
    var showExportVaultPin by remember { mutableStateOf(false) }
    var pendingPickerId by rememberSaveable { mutableStateOf<String?>(null) }
    val manual: ManualBackupViewModel = viewModel()
    val exportState by manual.state.collectAsStateWithLifecycle()
    val isPreparing = exportState.phase == ManualBackupPhase.PREPARING
    val isExporting = exportState.phase == ManualBackupPhase.SAVING
    var pendingRestoreUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val exportSuccessMetadata = exportState.takeIf { it.phase == ManualBackupPhase.SAVED }?.metadata

    fun finishExport() { pendingPickerId = null; manual.cancel() }

    // Each prepared archive owns a separate ActivityResult registration. Reading
    // the latest pending ID in a shared callback could misattribute an older result
    // to a newer archive. The restored marker only identifies a lost session.
    val registeredSessionId = exportState.id ?: pendingPickerId
    val exportLauncher = key(registeredSessionId) {
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            // Retain this non-secret marker through copying to report process loss.
            if (uri == null && pendingPickerId == registeredSessionId) pendingPickerId = null
            manual.save(registeredSessionId, uri)
        }
    }

    // No credential or vault key enters SavedState. A restored picker can only use a
    // still-live verified ciphertext session; process death requires starting again.
    LaunchedEffect(exportState.phase) {
        if (exportState.phase in setOf(ManualBackupPhase.READY, ManualBackupPhase.SAVED, ManualBackupPhase.MESSAGE)) pendingPickerId = null
        if (exportState.phase == ManualBackupPhase.IDLE && pendingPickerId != null) {
            pendingPickerId = null
            manual.interruptedPicker()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, manual, restore) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && context.findActivity()?.isChangingConfigurations != true) {
                restore.onBackground()
                if (showExportVaultPin || showExportPasswordDialog) {
                    showExportVaultPin = false; showExportPasswordDialog = false
                    ArchiveVaultSecurity.lockVault()
                    manual.cancel("Backup entry was interrupted. Start again; your vault is locked and no backup was saved.")
                }
                manual.onBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (context.findActivity()?.isChangingConfigurations != true) {
                manual.onBackground()
                if (showExportVaultPin || showExportPasswordDialog) ArchiveVaultSecurity.lockVault()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingRestoreUri = uri
            requireRecoveryFile = false
            val nameHint = uri.lastPathSegment.orEmpty()
            restoreAutomaticHint = when {
                nameHint.contains("RUN-Auto-", ignoreCase = true) -> true
                nameHint.contains("FocusBackup_", ignoreCase = true) -> false
                automaticRestore -> true
                else -> null
            }
            showRestorePasswordDialog = true
        }
    }


    fun chooseBackupFile() {
        showBackupPicker = false
        runCatching { importLauncher.launch(arrayOf("*/*")) }.onFailure {
            Toast.makeText(context, "Could not open the file picker.", Toast.LENGTH_LONG).show()
        }
    }

    val busy = isPreparing || isExporting || restoreState.phase != RestorePhase.IDLE ||
        showBackupPicker ||
        showExportVaultPin || showExportPasswordDialog || showRestorePasswordDialog ||
        exportState.phase in setOf(ManualBackupPhase.READY, ManualBackupPhase.PICKER)
    content(BackupActions(
        export = {
            if (!busy) {
                finishExport()
                if (ArchiveVaultSecurity.getVaultStatus(context) == ArchiveVaultSecurity.VaultStatus.ENABLED)
                    showExportVaultPin = true
                else showExportPasswordDialog = true
            }
        },
        restore = {
            if (!busy) {
                if (recentBackups.isNotEmpty()) showBackupPicker = true else chooseBackupFile()
            }
        },
        busy = busy
    ))

    if (showBackupPicker) AlertDialog(
        onDismissRequest = { showBackupPicker = false },
        title = { Text("Choose backup") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recentBackups.forEachIndexed { index, backup ->
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth().testTag("automatic_restore_${backup.created}"),
                        onClick = {
                            showBackupPicker = false
                            val uri = android.net.Uri.parse(backup.uri)
                            pendingRestoreUri = uri
                            restoreAutomaticHint = true
                            requireRecoveryFile = !hasSavedRecoveryKey
                            if (hasSavedRecoveryKey) restore.prepare(uri, null, true)
                            else showRestorePasswordDialog = true
                        },
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(backupTime(backup.created))
                            val size = android.text.format.Formatter.formatShortFileSize(context, backup.size)
                            Text(if (index == 0) "Latest · $size" else size, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::chooseBackupFile) { Text("Choose another file") } },
        dismissButton = { TextButton(onClick = { showBackupPicker = false }) { Text("Cancel") } },
    )

    if (showExportVaultPin) {
        ArchiveVaultUnlockDialog(
            onDismiss = { showExportVaultPin = false; ArchiveVaultSecurity.lockVault() },
            onVerify = { ArchiveVaultSecurity.verifyPasscodeAsync(context, it) },
            onSuccess = { showExportVaultPin = false; showExportPasswordDialog = true },
            title = "Unlock for this backup",
            description = "Enter your vault PIN to include private notes in this backup."
        )
    }
    if (showExportPasswordDialog) {
        ExportBackupPasswordDialog(
            isExporting = false,
            onDismiss = { showExportPasswordDialog = false; ArchiveVaultSecurity.lockVault() },
            onConfirm = { password ->
                // A second queued click can arrive before the dialog recomposes.
                if (showExportPasswordDialog) {
                    showExportPasswordDialog = false
                    manual.prepare(password)
                }
            }
        )
    }
    val maintaining by com.focusbyrj.app.util.backup.MaintenanceGate.busy.collectAsState()
    val recoveryNeeded by com.focusbyrj.app.util.backup.MaintenanceGate.recoveryNeeded.collectAsState()
    LaunchedEffect(recoveryNeeded, restoreState.phase, restoreState.recoveryPending) {
        if (!recoveryNeeded && restoreState.phase == RestorePhase.ERROR && restoreState.recoveryPending) {
            pendingRestoreUri = null
            restore.cancel()
        }
    }
    if ((isPreparing || isExporting) && !maintaining) {
        AlertDialog(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            onDismissRequest = {},
            title = { Text(if (isPreparing) "Preparing encrypted backup" else "Saving encrypted backup") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(exportState.message ?: if (isPreparing) "Preparing encrypted backup" else "Saving backup file")
                BackupElapsedLabel()
                if (isPreparing) Text("Keep Ayva open.", style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = {
                pendingPickerId = null
                manual.cancel(if (isExporting) "Saving stopped. The destination may contain an incomplete file. No saved app data was changed."
                    else "Preparation cancelled. No saved app data was changed; the vault remains locked.")
            }) { Text("Cancel") } }
        )
    }
    if (exportState.phase == ManualBackupPhase.READY) {
        AlertDialog(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            onDismissRequest = { finishExport() },
            title = { Text("Encrypted backup ready") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                exportState.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text("Choose where to save your backup. Keep the password for restore.")
                Text("Save within 10 minutes.", style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { Button(onClick = {
                val request = manual.chooseLocation()
                if (request != null) {
                    pendingPickerId = request
                    runCatching { exportLauncher.launch(BackupRestoreManager.generateBackupFileName()) }.onFailure {
                        pendingPickerId = null; manual.pickerUnavailable()
                    }
                }
            }) { Text("Choose save location") } },
            dismissButton = { TextButton(onClick = { finishExport() }) { Text("Discard") } }
        )
    }

    if (exportSuccessMetadata != null) {
        val meta = exportSuccessMetadata!!
        AlertDialog(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            onDismissRequest = { finishExport() },
            icon = { Icon(Icons.Filled.Security, contentDescription = null, tint = Color(0xFF10B981)) },
            title = { Text("Backup Saved Successfully") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Backup verified. Use its password to restore.")
                    Text("${meta.noteCount} notes · ${meta.taskCount} tasks · ${meta.habitCount} habits")
                    Text("${meta.planCount} plans · ${meta.drillCount} drill sessions · ${meta.restrictionCount} app rules", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = { finishExport() }) {
                    Text("Done")
                }
            }
        )
    }

    val manualError = exportState.takeIf { it.phase == ManualBackupPhase.MESSAGE }?.message
    if (manualError != null) {
        AlertDialog(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            onDismissRequest = { finishExport() },
            icon = { Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Backup Not Created") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { Text(manualError.orEmpty()) }
            },
            confirmButton = {
                Button(onClick = { finishExport() }) {
                    Text("OK")
                }
            }
        )
    }

    if (showRestorePasswordDialog && pendingRestoreUri != null) {
        val uri = pendingRestoreUri!!
        fun start(credential: String?) {
            if (!showRestorePasswordDialog) return
            showRestorePasswordDialog = false
            restore.prepare(uri, credential, true)
        }
        RestoreBackupPasswordDialog(
            isRestoring = isRestoring,
            onDismiss = { showRestorePasswordDialog = false; pendingRestoreUri = null },
            automaticDefault = restoreAutomaticHint,
            hasSavedKey = hasSavedRecoveryKey && !requireRecoveryFile,
            onSavedKey = { start(null) },
            onConfirm = { credential -> start(credential) }
        )
    }
    LaunchedEffect(restoreState.phase) {
        if (restoreState.phase == RestorePhase.SUCCESS) onRestored()
    }
    when (restoreState.phase) {
        RestorePhase.CHECKING, RestorePhase.APPLYING -> if (!maintaining) AlertDialog(
            onDismissRequest = {},
            title = { Text(if (restoreState.phase == RestorePhase.CHECKING) "Checking backup" else "Restoring data") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(restoreState.message ?: if (restoreState.phase == RestorePhase.CHECKING) "Checking backup contents" else "Restoring saved data")
                BackupElapsedLabel()
                Text("Keep the app open until this finishes.", style = MaterialTheme.typography.bodySmall)
            } }, confirmButton = {},
            dismissButton = { if (restoreState.phase == RestorePhase.CHECKING) TextButton(onClick = { restore.cancel() }) { Text("Cancel") } }
        )
        RestorePhase.REVIEW -> RestoreReviewDialog(restoreState, restore::chooseRestoreMode, restore::acceptReview) { restore.cancel() }
        RestorePhase.UNLOCK_SAVED_KEY, RestorePhase.UNLOCK -> {
            ArchiveVaultUnlockDialog(
                onDismiss = { restore.cancel(); ArchiveVaultSecurity.lockVault() },
                onVerify = { pin -> ArchiveVaultSecurity.verifyPasscodeAsync(context, pin) },
                onSuccess = {
                    if (restoreState.phase == RestorePhase.UNLOCK_SAVED_KEY) restore.authorizeSavedKey()
                    else restore.authorizeRestore()
                },
                title = "Confirm your vault PIN",
                description = if (restoreState.phase == RestorePhase.UNLOCK_SAVED_KEY) "Use this phone’s saved recovery key. Vault protection stays on." else "Restore private data here. Vault protection stays on."
            )
        }
        RestorePhase.SETUP_PIN -> ConfigureRestoredVaultPinDialog(
            isRestoring = false, onDismiss = { restore.cancel() }, onConfirm = { restore.confirm(it) }
        )
        RestorePhase.SUCCESS -> AlertDialog(
            onDismissRequest = { pendingRestoreUri = null; restore.cancel() },
            title = { Text("Restore complete") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!restoreState.replace) Text("Copies imported.")
                restoreState.metadata?.let {
                    Text("${it.noteCount} notes · ${it.taskCount} tasks · ${it.habitCount} habits")
                    it.warnings.forEach { warning -> Text(warning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            } },
            confirmButton = { Button(onClick = { pendingRestoreUri = null; restore.cancel() }) { Text("Done") } }
        )
        RestorePhase.ERROR -> {
            var details by remember { mutableStateOf(false) }
            if (!recoveryNeeded) AlertDialog(onDismissRequest = { restore.cancel() }, title = { Text("Restore not completed") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (com.focusbyrj.app.util.backup.MaintenanceGate.recoveryRequired) "Restart the app to finish recovery. Keep your backup file."
                        else if (restoreState.needsBackupFile) "Choose the backup file again. Its folder may be unavailable."
                        else if (restoreState.needsRecoveryFile) "This backup needs its original recovery file."
                        else restoreState.message?.substringBefore('\n') ?: "Check the recovery key and available storage, then try again.")
                    TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Details") }
                    if (details) Text(restoreState.message.orEmpty(), style = MaterialTheme.typography.bodySmall)
                } },
                confirmButton = { TextButton(onClick = {
                    val chooseFile = restoreState.needsBackupFile
                    requireRecoveryFile = restoreState.needsRecoveryFile
                    restore.cancel()
                    if (chooseFile) {
                        pendingRestoreUri = null
                        runCatching { importLauncher.launch(arrayOf("*/*")) }.onFailure {
                            Toast.makeText(context, "No backup file picker is available.", Toast.LENGTH_LONG).show()
                        }
                    } else if (pendingRestoreUri != null) showRestorePasswordDialog = true
                }) { Text(if (restoreState.needsBackupFile) "Choose backup" else "Try again") } },
                dismissButton = { TextButton(onClick = { pendingRestoreUri = null; restore.cancel() }) { Text("Close") } }
            )
        }
        RestorePhase.IDLE -> Unit
    }
}

/** Shared confirmation surface: opening/checking a file never authorizes replacement. */
@Composable
internal fun RestoreReviewDialog(
    state: RestoreState,
    onModeChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showOptions by rememberSaveable { mutableStateOf(!state.canReplace) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
            onDismissRequest = { onDismiss() },
            title = { Text(if (state.replace) "Restore this snapshot?" else "Import extra copies?") },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.createdAt > 0) Text(backupTime(state.createdAt), style = MaterialTheme.typography.titleSmall)
                Text("${state.notes} notes · ${state.tasks} tasks")
                Text(if (state.replace) "Replaces current data in the categories included in this backup."
                    else "Adds copies of records and applies settings from the backup.")
                Text("Ayva saves a recovery point before continuing.", style = MaterialTheme.typography.bodySmall)
                if (state.canReplace) {
                    TextButton(onClick = { showOptions = !showOptions }) {
                        Text(if (showOptions) "Hide restore options" else "Other restore options")
                    }
                    if (showOptions) {
                        FilterChip(state.replace, { onModeChange(true) }, label = { Text("Restore snapshot") })
                        FilterChip(!state.replace, { onModeChange(false) }, label = { Text("Add as copies") })
                    }
                } else Text("This backup can only be imported as copies.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "Hide details" else "What’s included") }
                if (showDetails) {
                    state.scope.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (!state.replace) Text("Importing again adds more copies. Existing chat and drill results are kept on ID conflicts.", style = MaterialTheme.typography.bodySmall)
                    Text("Active drills end. Incomplete routine rewards aren’t resumed. Phone permissions, folder access and device keys stay on this phone.", style = MaterialTheme.typography.bodySmall)
                }
            } },
            confirmButton = { Button(onClick = onConfirm) { Text(if (state.replace) "Restore backup" else "Import copies") } },
            dismissButton = { TextButton(onClick = { onDismiss() }) { Text("Cancel") } }
        )
}

/** A running clock, never a guessed ETA or percentage. No content/credentials collected. */
@androidx.compose.runtime.Composable
internal fun BackupElapsedLabel() {
    val start = androidx.compose.runtime.remember { android.os.SystemClock.elapsedRealtime() }
    val elapsed = androidx.compose.runtime.produceState(0L) {
        while (true) { value = (android.os.SystemClock.elapsedRealtime() - start) / 1000; kotlinx.coroutines.delay(1000) }
    }
    Text("This step: ${elapsed.value / 60}m ${elapsed.value % 60}s", style = MaterialTheme.typography.bodySmall)
}
