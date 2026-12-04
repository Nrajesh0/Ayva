package com.focusbyrj.app.ui.screens

import com.focusbyrj.app.ui.tours.*

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.focusbyrj.app.util.backup.BackupActivityLog
import com.focusbyrj.app.util.backup.AutomaticBackupConfig
import com.focusbyrj.app.util.backup.AutomaticBackupStore
import com.focusbyrj.app.util.backup.ManagedBackup
import com.focusbyrj.app.util.backup.MaintenanceGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.focusbyrj.app.ui.components.*

@Composable
fun DataRecoveryScreen(nav: NavController, onRestored: () -> Unit = {}) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val revision by AutomaticBackupStore.revision.collectAsState()
    val recoveryRequired by MaintenanceGate.recoveryNeeded.collectAsState()
    var config by remember { mutableStateOf<AutomaticBackupConfig?>(null) }
    var recentBackups by remember { mutableStateOf<List<ManagedBackup>>(emptyList()) }
    LaunchedEffect(context, revision) {
        val (loaded, backups) = withContext(Dispatchers.IO) {
            val store = AutomaticBackupStore(context)
            val settings = runCatching { store.config() }.getOrNull()
            val records = if (settings == null) emptyList() else runCatching {
                store.records().asReversed().filter { it.stream == settings.stream && it.keyId == settings.keyId }.take(30)
            }.getOrDefault(emptyList())
            settings to records
        }
        config = loaded
        recentBackups = backups
    }
    var activity by remember { mutableStateOf(false) }
    var snapshots by remember { mutableStateOf(false) }
    var recoveryTools by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val target = SettingsSearchCatalog.id(LocalSettingsSearchTarget.current)
    LaunchedEffect(target) {
        if (target == "data.snapshots") snapshots = true
        if (target == "data.activity") activity = true
        if (target in setOf("data.verify", "data.snapshots", "data.repair", "data.drafts", "data.storage")) recoveryTools = true
    }
    val backupTour = rememberSpotlightTour(AppTours.backups)
    SettingsMenuPage("Data & recovery", nav, Modifier.pauseTourOnInteraction(backupTour)) {
        BackupFlow(onRestored, recentBackups = recentBackups) { actions ->
            DataRecoveryTools { open ->
                if (recoveryRequired) SettingsMenuRow(Icons.Default.Restore, "Finish interrupted recovery") {
                    GrantButton("Review") { open("recovery") }
                }
                val settings = config
                val setupComplete = settings?.keyAcknowledged == true
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        .settingsSearchTarget("data.automatic").spotlightTarget(backupTour, "automatic_backup"),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Automatic backups", style = MaterialTheme.typography.titleLarge)
                        val status = when {
                            settings == null -> "Review setup"
                            settings.problem.isNotBlank() -> "Needs attention"
                            !setupComplete -> "Save encrypted backups on a schedule."
                            !settings.enabled -> "Schedule paused"
                            else -> "${backupFrequencyLabel(settings.frequency)} · ${backupHealth(settings)}"
                        }
                        Text(status, style = MaterialTheme.typography.bodyMedium)
                        if (settings != null && setupComplete) {
                            Text("Last backup: ${backupTime(settings.lastSuccess)}", style = MaterialTheme.typography.bodySmall)
                            if (settings.enabled) Text("Next backup: ${backupTime(settings.nextDue)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(enabled = !actions.busy, onClick = { SettingsNavigation.open(nav, "data.automatic") }) {
                            Text(if (setupComplete) "Manage backups" else "Set up backups")
                        }
                    }
                }
                SettingsMenuRow(
                    Icons.Default.CloudDownload, "Restore encrypted backup",
                    Modifier.settingsSearchTarget("data.restore"), onClick = actions.restore.takeUnless { actions.busy },
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                SettingsMenuRow(
                    Icons.Default.CloudUpload, "Create manual backup",
                    Modifier.settingsSearchTarget("data.export").spotlightTarget(backupTour, "manual_backup"),
                    onClick = actions.export.takeUnless { actions.busy },
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                SettingsMenuRow(
                    Icons.Default.History, "Backup activity",
                    Modifier.settingsSearchTarget("data.activity"), onClick = { activity = true },
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                SpotlightTour(backupTour, enabled = !actions.busy && !activity && !snapshots && !recoveryTools && !recoveryRequired)
                TextButton(onClick = { recoveryTools = !recoveryTools }, modifier = Modifier.spotlightTarget(backupTour, "recovery_tools")) {
                    Text(if (recoveryTools) "Hide recovery tools" else "More recovery tools")
                }
                if (recoveryTools) {
                    SettingsMenuRow(Icons.Default.VerifiedUser, "Verify a backup", Modifier.settingsSearchTarget("data.verify")) { GrantButton("Verify") { open("backup") } }
                    SettingsMenuRow(Icons.Default.History, "Safety snapshots", Modifier.settingsSearchTarget("data.snapshots")) { GrantButton("Open") { snapshots = true } }
                    if (!recoveryRequired && target == "data.repair")
                        SettingsMenuRow(Icons.Default.Restore, "Interrupted restore", Modifier.settingsSearchTarget("data.repair")) { GrantButton("Review") { open("recovery") } }
                    SettingsMenuRow(Icons.Default.Description, "Saved drafts", Modifier.settingsSearchTarget("data.drafts")) { GrantButton("Review") { open("drafts") } }
                    SettingsMenuRow(Icons.Default.Storage, "Storage", Modifier.settingsSearchTarget("data.storage")) { GrantButton("Manage") { open("storage") } }
                }
            }
        }
    }
    if (snapshots) SafetySnapshotsBottomSheet { snapshots = false }
    if (activity) BackupActivityDialog { activity = false }
}

@Composable
private fun BackupActivityDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<BackupActivityLog.Entry>?>(null) }
    var error by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        error = false
        try {
            entries = withContext(Dispatchers.IO) { BackupActivityLog.entries(context) }
        } catch (cause: CancellationException) {
            throw cause
        } catch (_: Exception) {
            error = true
        }
    }
    if (clear) {
        AlertDialog(
            onDismissRequest = { clear = false },
            title = { Text("Clear backup activity?") },
            text = { Text("This removes the activity list. Your backups and recovery snapshots stay on this device.") },
            confirmButton = {
                TextButton(onClick = {
                    clear = false
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { BackupActivityLog.clear(context) }
                            refresh++
                        } catch (cause: CancellationException) { throw cause }
                        catch (_: Exception) { error = true }
                    }
                }) { Text("Clear history") }
            },
            dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } }
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Backup activity") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val rows = entries
                    when {
                        error -> {
                            Text("Could not read backup activity.")
                            TextButton(onClick = { refresh++ }) { Text("Retry") }
                        }
                        rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        rows.isEmpty() -> Text("Your backup and restore activity will appear here.")
                        else -> for (row in rows) {
                            Text(row.operation.title, style = MaterialTheme.typography.titleSmall)
                            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.timestamp))
                            Text(listOfNotNull(row.outcome.label, row.reason?.label, date).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
            dismissButton = { if (error || entries?.isNotEmpty() == true) TextButton(onClick = { clear = true }) { Text("Clear history") } }
        )
    }
}
