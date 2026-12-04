/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.util.backup

import com.focusbyrj.app.data.bills.BillsStore
import com.focusbyrj.app.util.assistant.AssistantPlanningArchive
import com.focusbyrj.app.util.assistant.AssistantStateLock
import kotlinx.coroutines.sync.withLock
import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.focusbyrj.app.data.AppRestriction
import com.focusbyrj.app.data.FocusDatabase
import com.focusbyrj.app.data.FocusSchedule
import com.focusbyrj.app.data.Habit
import com.focusbyrj.app.data.HabitLog
import com.focusbyrj.app.data.HabitType
import com.focusbyrj.app.data.RecurrencePattern
import com.focusbyrj.app.data.Task
import com.focusbyrj.app.data.TaskDao
import com.focusbyrj.app.data.TaskType
import com.focusbyrj.app.data.note.NoteDao
import com.focusbyrj.app.data.note.NoteEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Records encrypted recovery snapshots providing three complementary layers of protection
 * against accidental data loss:
 *
 * ## 1. Rolling Daily Auto-Backup (7-day retention)
 * Writes a lightweight JSON snapshot of all notes, tasks, habits, schedules, and restrictions
 * to internal storage (`files/auto_backups/`).
 * These use device-key AES-GCM encryption, not a portable user password.
 * They contain records and media references, not media bytes. Keeps the last 7 daily snapshots,
 * rotating the oldest automatically.
 *
 * ## 2. Pre-Destructive-Operation Snapshots
 * Before any bulk delete (empty trash, clean restore, 30-day trash purge, sync mass-delete anomaly),
 * a timestamped snapshot is written to `files/auto_backups/pre_op/`. This gives a deterministic recovery
 * point that can be inspected manually or used by a recovery tool.
 *
 * ## 3. Sync Anomaly Snapshots
 * When the sync engine detects a >40% drop in local data (SYNC_ANOMALY), an emergency
 * snapshot is written immediately before the sync result is rejected. This captures the
 * "last known good" state.
 *
 * ## Recovery
 * Snapshots are encrypted, device-bound containers. They cannot recover a lost device key
 * or deleted attachments. Use a verified portable encrypted backup for complete recovery.
 *
 * For full encrypted backups (with user password), see [BackupRestoreManager].
 */
object DataSafetyManager {

    private const val TAG = "DataSafetyManager"
    private const val AUTO_BACKUP_DIR = "auto_backups"
    private const val PRE_OP_DIR = "auto_backups/pre_op"
    private const val DAILY_PREFIX = "daily_"
    private const val PRE_OP_PREFIX = "pre_op_"
    private const val MAX_DAILY_BACKUPS = 7
    private const val MAX_PRE_OP_BACKUPS = 10
    private val snapshotFiles = Any()
    private val snapshotPinEpoch = java.util.concurrent.atomic.AtomicLong()
    private val protectedInputs = mutableSetOf<File>()

    // ──────────────────────────────────────────────────────────────────────
    // Public API
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Writes a daily rolling multi-table snapshot to internal storage.
     * Rotates the oldest backup if more than [MAX_DAILY_BACKUPS] exist.
     *
     * Call this from [AutoBackupWorker] (WorkManager, once per day).
     */
    suspend fun writeDailyBackup(
        context: Context,
        noteDao: NoteDao,
        focusDb: FocusDatabase? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val activity = BackupActivityLog.begin(context, BackupActivityLog.Operation.SNAPSHOT_CREATE)
        var outcome = BackupActivityLog.Outcome.FAILED
        try {
            MaintenanceGate.shared {
                val dir = ensureDir(context, AUTO_BACKUP_DIR)
                val pinEpoch = snapshotPinEpoch.get()
                val (noteCount, payload) = captureSnapshot(context, noteDao, focusDb)

                val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
                val file = File(dir, "${DAILY_PREFIX}${dateStamp}.json")
                synchronized(snapshotFiles) {
                    check(file.canonicalFile !in protectedInputs) { "This daily snapshot is being restored." }
                    check(pinEpoch % 2L == 0L && pinEpoch == snapshotPinEpoch.get()) { "Vault settings changed during snapshot creation. Retry." }
                    writeAtomically(file, payload)
                    rotateSnapshots(dir, DAILY_PREFIX, MAX_DAILY_BACKUPS, file)
                }

                Log.i(TAG, "Daily auto-backup written: $noteCount notes → ${file.name}")
                outcome = BackupActivityLog.Outcome.COMPLETED
                true
            }
        } catch (error: CancellationException) {
            outcome = BackupActivityLog.Outcome.INTERRUPTED
            throw error
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write daily auto-backup", e)
            false
        } finally {
            BackupActivityLog.finish(context, activity, outcome)
        }
    }

    /**
     * Overload for backward-compatibility with note-only callers.
     */
    suspend fun writeDailyBackup(context: Context, noteDao: NoteDao): Boolean =
        writeDailyBackup(context, noteDao, null)

    /**
     * Writes a pre-destructive-operation snapshot capturing notes and FocusDatabase entities.
     * Call this BEFORE any of: emptyTrash, cleanRestore, bulk sync delete, 30-day trash purge.
     *
     * @param operationTag Human-readable tag identifying the operation, e.g. "emptyTrash", "cleanRestore"
     * @return The snapshot file path on success, null on failure
     */
    suspend fun writePreOpSnapshot(
        context: Context,
        noteDao: NoteDao,
        operationTag: String,
        focusDb: FocusDatabase? = null
    ): String? = withContext(Dispatchers.IO) {
        val activity = BackupActivityLog.begin(context, BackupActivityLog.Operation.SNAPSHOT_CREATE)
        var outcome = BackupActivityLog.Outcome.FAILED
        try {
            MaintenanceGate.shared {
                val dir = ensureDir(context, PRE_OP_DIR)
                val pinEpoch = snapshotPinEpoch.get()
                val (noteCount, payload) = captureSnapshot(context, noteDao, focusDb)

                val ts = System.currentTimeMillis()
                val safeTag = operationTag.replace(Regex("[^a-zA-Z0-9_]"), "_")
                val file = File(dir, "${PRE_OP_PREFIX}${safeTag}_${ts}_${UUID.randomUUID()}.json")
                synchronized(snapshotFiles) {
                    check(pinEpoch % 2L == 0L && pinEpoch == snapshotPinEpoch.get()) { "Vault settings changed during snapshot creation. Retry." }
                    writeAtomically(file, payload)
                    rotateSnapshots(dir, PRE_OP_PREFIX, MAX_PRE_OP_BACKUPS, file)
                }

                Log.i(TAG, "Pre-op snapshot written for '$operationTag': $noteCount notes → ${file.name}")
                outcome = BackupActivityLog.Outcome.COMPLETED
                file.absolutePath
            }
        } catch (error: CancellationException) {
            outcome = BackupActivityLog.Outcome.INTERRUPTED
            throw error
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write pre-op snapshot for '$operationTag'", e)
            null
        } finally {
            BackupActivityLog.finish(context, activity, outcome)
        }
    }

    /**
     * Overload for backward-compatibility with note-only callers.
     */
    suspend fun writePreOpSnapshot(
        context: Context,
        noteDao: NoteDao,
        operationTag: String
    ): String? = writePreOpSnapshot(context, noteDao, operationTag, null)

    /**
     * Writes an emergency snapshot when an anomaly is detected (>40% data drop).
     */
    suspend fun writeEmergencySnapshot(
        context: Context,
        noteDao: NoteDao,
        focusDb: FocusDatabase? = null
    ): String? = writePreOpSnapshot(context, noteDao, "SYNC_ANOMALY_EMERGENCY", focusDb)

    suspend fun writeEmergencySnapshot(context: Context, noteDao: NoteDao): String? =
        writeEmergencySnapshot(context, noteDao, null)

    /**
     * Returns a list of all auto-backup files (daily + pre-op) sorted newest first.
     * Useful for displaying a recovery list in settings UI.
     */
    fun listAvailableSnapshots(context: Context): List<SnapshotInfo> = runCatching {
        readSnapshotList(context)
    }.getOrElse {
        Log.e(TAG, "Failed to list snapshots", it)
        emptyList()
    }

    internal suspend fun loadSnapshots(context: Context): List<SnapshotInfo> =
        withContext(Dispatchers.IO) { readSnapshotList(context) }

    private fun readSnapshotList(context: Context): List<SnapshotInfo> {
        val dailyDir = File(context.filesDir, AUTO_BACKUP_DIR)
        val preOpDir = File(context.filesDir, PRE_OP_DIR)
        val taskOnlyDir = File(context.filesDir, TaskRecoveryStore.DIRECTORY)
        val files = mutableListOf<File>()
        if (dailyDir.exists()) files.addAll(checkNotNull(dailyDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }) { "Could not read safety snapshots." })
        if (preOpDir.exists()) files.addAll(checkNotNull(preOpDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }) { "Could not read safety snapshots." })
        if (taskOnlyDir.exists()) files.addAll(checkNotNull(taskOnlyDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }) { "Could not read safety snapshots." })
        files.sortByDescending { it.lastModified() }
        return files.map { file ->
            val tag = when {
                file.parentFile == taskOnlyDir -> "Task recovery"
                file.name.startsWith(DAILY_PREFIX) -> "Daily"
                file.name.contains("SYNC_ANOMALY") -> "Emergency (Sync Anomaly)"
                else -> "Pre-Op"
            }
            // Read JSON once to extract createdAt, noteCount, taskCount — avoids repeated IO per item in the UI list.
            val (jsonCreatedAt, noteCount, taskCount) = try {
                val text = readAtomically(file)
                val obj = JSONObject(text)
                Triple(
                    obj.optLong("createdAt", 0L).takeIf { it > 0L } ?: file.lastModified(),
                    obj.optInt("noteCount", -1),
                    obj.optInt("taskCount", -1)
                )
            } catch (_: Exception) {
                Triple(file.lastModified(), -1, -1)
            }
            SnapshotInfo(
                tag = tag,
                fileName = file.name,
                absolutePath = file.absolutePath,
                createdAtMs = jsonCreatedAt,
                sizeBytes = file.length(),
                noteCount = noteCount,
                taskCount = taskCount
            )
        }
    }

    /**
     * Reads the note count from a snapshot file for quick validation.
     * Returns -1 on failure.
     */
    fun readSnapshotNoteCount(snapshotPath: String): Int {
        return try {
            val text = readAtomically(File(snapshotPath))
            val obj = JSONObject(text)
            obj.optInt("noteCount", -1)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read snapshot note count: $snapshotPath", e)
            -1
        }
    }

    /**
     * Reads the task count from a snapshot file.
     * Returns -1 on failure or if not present.
     */
    fun readSnapshotTaskCount(snapshotPath: String): Int {
        return try {
            val text = readAtomically(File(snapshotPath))
            val obj = JSONObject(text)
            obj.optInt("taskCount", -1)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read snapshot task count: $snapshotPath", e)
            -1
        }
    }

    /**
     * Purges notes and tasks that have been in the trash for longer than [retentionDays] (default: 30 days).
     * If any expired items are found, takes a pre-op safety snapshot first before permanently deleting.
     *
     * @return Total number of permanently deleted expired items (notes + tasks).
     */
    suspend fun purgeExpiredTrash(
        context: Context,
        noteDao: NoteDao,
        taskDao: TaskDao? = null,
        retentionDays: Int = 30,
        focusDb: FocusDatabase? = null
    ): Int = withContext(Dispatchers.IO) {
        var activity: UUID? = null
        var outcome = BackupActivityLog.Outcome.FAILED
        try {
            MaintenanceGate.shared {
                val cutoffMs = System.currentTimeMillis() - (retentionDays * 24L * 60L * 60L * 1000L)
                val expiredNotes = noteDao.getExpiredTrashedNotes(cutoffMs)
                val expiredTasks = taskDao?.getExpiredTrashedTasks(cutoffMs).orEmpty()
                if (expiredNotes.isEmpty() && expiredTasks.isEmpty()) return@shared 0
                activity = BackupActivityLog.begin(context, BackupActivityLog.Operation.TRASH_CLEANUP)
                checkNotNull(writePreOpSnapshot(context, noteDao, "auto_purge_30d_trash", focusDb)) {
                    "Safety snapshot failed; expired trash was retained."
                }
                val key = com.focusbyrj.app.data.note.ArchiveVaultSecurity.getActiveVaultSubKey()
                val purgedNotes = try {
                    expiredNotes.sumOf { note ->
                        noteDao.purgeExpiredNote(note.id, note.trashedAt, note.updatedAt, cutoffMs).also { deleted ->
                            if (deleted == 1) com.focusbyrj.app.data.note.MediaRetirement.beforeChange(note, null, key)
                        }
                    }
                } finally {
                    key?.fill(0)
                }
                val purgedTasks = taskDao?.let { dao ->
                    expiredTasks.sumOf { task ->
                        dao.purgeExpiredTask(task.id, task.trashedAt, task.updatedAt, cutoffMs)
                    }
                } ?: 0
                outcome = BackupActivityLog.Outcome.COMPLETED
                purgedNotes + purgedTasks
            }
        } catch (error: CancellationException) {
            outcome = BackupActivityLog.Outcome.INTERRUPTED
            throw error
        } catch (error: Exception) {
            if (activity == null) activity = BackupActivityLog.begin(context, BackupActivityLog.Operation.TRASH_CLEANUP)
            Log.e(TAG, "Failed to purge expired trash", error)
            0
        } finally {
            BackupActivityLog.finish(context, activity, outcome,
                BackupActivityLog.Reason.CLEANUP.takeIf { outcome == BackupActivityLog.Outcome.FAILED })
        }
    }

    suspend fun purgeExpiredTrash(
        context: Context,
        noteDao: NoteDao,
        retentionDays: Int = 30
    ): Int = purgeExpiredTrash(context, noteDao, null, retentionDays, null)

    /**
     * Restores notes and FocusDatabase entities from a snapshot file into the database.
     * Takes an emergency/pre-restore snapshot of the current state before applying the restore.
     *
     * @param snapshotPath Absolute path to the snapshot JSON file
     * @param focusDb Optional FocusDatabase to restore tasks, habits, schedules, and restrictions
     * @return Result containing the total number of restored items on success, or an Exception on failure
     */
    suspend fun restoreSnapshot(
        context: Context,
        snapshotPath: String,
        noteDao: NoteDao,
        focusDb: FocusDatabase? = null
    ): Result<Int> = restoreSnapshotInternal(context, snapshotPath, noteDao, focusDb, null, true)

    internal suspend fun restoreSnapshotAuthorized(
        context: Context,
        snapshotPath: String,
        noteDao: NoteDao,
        focusDb: FocusDatabase?,
        authorization: BackupRestoreManager.RestoreAuthorization?
    ): Result<Int> = restoreSnapshotInternal(context, snapshotPath, noteDao, focusDb, authorization, false)

    internal const val LINEAGE_PREFS = "note_storage_lineage"
    internal fun noteLineage(context: Context): String =
        context.getSharedPreferences(LINEAGE_PREFS, 0).getString("generation", null) ?: "initial"

    internal fun <T> duringSnapshotPinChange(action: () -> T): T {
        synchronized(snapshotFiles) { snapshotPinEpoch.incrementAndGet() }
        try {
            return action()
        } finally {
            synchronized(snapshotFiles) { snapshotPinEpoch.incrementAndGet() }
        }
    }

    internal fun removeSnapshotPinProtection(context: Context, key: ByteArray) = synchronized(snapshotFiles) {
        for (directory in listOf(AUTO_BACKUP_DIR, PRE_OP_DIR)) {
            val dir = File(context.filesDir, directory)
            if (!dir.exists()) continue
            val snapshots = checkNotNull(dir.listFiles()).filter { it.isFile }.map {
                File(dir, it.name.removeSuffix(".bak").removeSuffix(".new"))
            }.filter { it.extension == "json" && (it.exists() || File(it.path + ".bak").exists()) }.distinct()
            for (file in snapshots) {
                check(file.canonicalFile !in protectedInputs) { "A snapshot is being restored." }
                val root = JSONObject(readAtomically(file))
                val rows = root.optJSONArray("notes") ?: continue
                var changed = false
                var hasProtectedRows = false
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    val envelope = NoteEntity(id = row.getLong("id"), content = row.getString("content"), isArchived = true,
                        legacyArticleMetadata = row.optString("legacyArticleMetadata").takeIf { it.isNotEmpty() })
                    if (!com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(envelope)) continue
                    val result = com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.tryDecryptNotePayload(envelope, key)
                    if (result !is com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.DecryptionResult.Success) {
                        // A snapshot may already contain data from an earlier vault. Keep that
                        // envelope intact while recovering the rows that use the current key.
                        hasProtectedRows = true
                        continue
                    }
                    val bytes = com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.encodePayload(result.note)
                    try {
                        val fields = JSONObject(String(bytes, Charsets.UTF_8))
                        for (name in fields.keys()) row.put(name, fields.get(name))
                        row.remove("legacyArticleMetadata")
                    } finally { bytes.fill(0) }
                    changed = true
                }
                if (!hasProtectedRows && root.optString("vaultStatus") != "DISABLED") {
                    root.put("vaultStatus", "DISABLED")
                    changed = true
                }
                if (changed) {
                    RestoreJournal.preservePinSnapshot(context, file)
                    writeAtomically(file, root.toString())
                }
            }
        }
    }

    internal suspend fun snapshotNeedsVault(context: Context, path: String, noteDao: NoteDao): Boolean =
        withContext(Dispatchers.IO) {
            val file = File(path).canonicalFile
            if (file.parentFile == File(context.filesDir, TaskRecoveryStore.DIRECTORY).canonicalFile) return@withContext false
            val root = JSONObject(readAtomically(file))
            val vaultEnabled = com.focusbyrj.app.data.note.ArchiveVaultSecurity.isEnabledForSnapshot(context, root.optString("vaultStatus"))
            val notes = root.optJSONArray("notes") ?: return@withContext false
            val sameLineage = root.optString("noteLineage", "initial") == noteLineage(context)
            for (index in 0 until notes.length()) {
                val row = notes.getJSONObject(index)
                if (com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(NoteEntity(content = row.optString("content"))) || vaultEnabled && row.optBoolean("isArchived")) return@withContext true
                if (sameLineage && !row.isNull("createdAt")) {
                    val live = noteDao.getNoteByIdSync(row.optLong("id"))
                    if (live != null && live.createdAt == row.optLong("createdAt") &&
                        (vaultEnabled && live.isArchived ||
                            com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(live))) return@withContext true
                }
            }
            false
        }

    private suspend fun restoreSnapshotInternal(
        context: Context,
        snapshotPath: String,
        noteDao: NoteDao,
        focusDb: FocusDatabase?,
        authorization: BackupRestoreManager.RestoreAuthorization?,
        allowActiveVault: Boolean
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            Result.success(BackupActivityLog.track(context, BackupActivityLog.Operation.SNAPSHOT_RESTORE) {
                AssistantStateLock.mutex.withLock {
                    val input = File(snapshotPath).canonicalFile
                    if (input.parentFile == File(context.filesDir, TaskRecoveryStore.DIRECTORY).canonicalFile) {
                        restoreSnapshotUnlocked(context, input.path, noteDao, focusDb)
                    } else {
                        synchronized(snapshotFiles) { protectedInputs.add(input) }
                        try {
                            RestoreJournal.mutate(context) {
                                val key = authorization?.copyKey(context) ?: if (allowActiveVault) {
                                    com.focusbyrj.app.data.note.ArchiveVaultSecurity.getActiveVaultSubKey()
                                } else null
                                try {
                                    restoreSnapshotUnlocked(context, input.path, noteDao, focusDb, key)
                                } finally {
                                    key?.fill(0)
                                }
                            }
                        } finally {
                            synchronized(snapshotFiles) { protectedInputs.remove(input) }
                            if (!allowActiveVault) com.focusbyrj.app.data.note.ArchiveVaultSecurity.lockVault()
                        }
                    }
                }.getOrThrow()
            })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun restoreSnapshotUnlocked(
        context: Context, snapshotPath: String, noteDao: NoteDao, focusDb: FocusDatabase?, activeSubKey: ByteArray? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        var priorNotes: List<NoteEntity>? = null
        var assistantRecovery: AssistantPlanningArchive.Recovery? = null
        val priorMode = context.getSharedPreferences("ayva_composer", 0).getString("mode", null)
        try {
            val file = File(snapshotPath)
            if (!file.exists()) {
                return@withContext Result.failure(IllegalArgumentException("Snapshot file not found: $snapshotPath"))
            }

            // Task-only recovery is a separate format and never enters Notes recovery.
            // Route by its dedicated directory before any all-data snapshot is created.
            if (file.canonicalFile.parentFile == File(context.filesDir, TaskRecoveryStore.DIRECTORY).canonicalFile) {
                return@withContext TaskRecoveryStore.restore(context, snapshotPath,
                    requireNotNull(focusDb) { "Task database is required for task recovery" })
            }

            val root = JSONObject(readAtomically(file))
            // A restore is destructive. Do not proceed unless the rollback point is durable.
            checkNotNull(writePreOpSnapshot(context, noteDao, "pre_restore", focusDb)) {
                "Could not create the required pre-restore safety snapshot. No data was changed."
            }

            // Validate new planning metadata before Notes or native tasks can be changed.
            root.optJSONArray("tasks")?.let { array ->
                com.focusbyrj.app.data.TaskPlanning.validateGraph((0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    Task(id = obj.optLong("id", 0L), title = obj.getString("title"), planningJson = obj.optString("planningJson", ""))
                })
            }
            require(!root.has("assistantPlanningRecovery")) { "This snapshot preserved damaged planning storage. Its encrypted recovery bytes were retained; choose a snapshot with readable plans before restoring." }
            val assistantPlanning = root.optJSONObject("assistantPlanning")
            val bills = if (root.has("bills")) root.getJSONObject("bills").also(BillsStore::decode) else null
            if (focusDb != null) {
                AssistantPlanningArchive.preflight(context, assistantPlanning, clean = false)
                assistantRecovery = AssistantPlanningArchive.captureRecovery(context)
            }
            priorNotes = noteDao.getAllNotesList()
            val otherLineage = root.optString("noteLineage", "initial") != noteLineage(context)
            var totalRestored = 0

            // 1. Restore Notes
            val notesArr = root.optJSONArray("notes")
            if (notesArr != null && notesArr.length() > 0) {
                val restoredNotes = mutableListOf<NoteEntity>()
                for (i in 0 until notesArr.length()) {
                    val obj = notesArr.getJSONObject(i)
                    val note = NoteEntity(
                        id = obj.optLong("id", 0L),
                        title = obj.optString("title", ""),
                        content = obj.optString("content", ""),
                        isChecklist = obj.optBoolean("isChecklist", false),
                        checklistJson = obj.optString("checklistJson", "[]"),
                        labelsJson = obj.optString("labelsJson", "[]"),
                        imageUrisJson = obj.optString("imageUrisJson", "[]"),
                        audioUrisJson = obj.optString("audioUrisJson", "[]"),
                        colorKey = obj.optString("colorKey", "default"),
                        fontKey = obj.optString("fontKey", "default"),
                        isPinned = obj.optBoolean("isPinned", false),
                        isArchived = obj.optBoolean("isArchived", false),
                        isTrashed = obj.optBoolean("isTrashed", false),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                        sortPosition = if (obj.isNull("sortPosition")) null else obj.getLong("sortPosition"),
                        legacyArticleMetadata = obj.optString("legacyArticleMetadata").takeIf { it.isNotEmpty() },
                        trashedAt = if (obj.has("trashedAt") && !obj.isNull("trashedAt")) obj.getLong("trashedAt") else null,
                        deletedAt = if (obj.has("deletedAt") && !obj.isNull("deletedAt")) obj.getLong("deletedAt") else null
                    )
                    restoredNotes.add(note)
                }

                if (restoredNotes.isNotEmpty()) {
                    val safeToRestoreNotes = mutableListOf<NoteEntity>()
                    val vaultEnabled = com.focusbyrj.app.data.note.ArchiveVaultSecurity.isEnabledForSnapshot(context, root.optString("vaultStatus"))
                    for (original in restoredNotes) {
                        val occupying = noteDao.getNoteByIdSync(original.id)
                        val snapshotNote = if (occupying != null && (occupying.createdAt != original.createdAt || otherLineage)) original.copy(id = 0L) else original
                        val liveNote = occupying.takeIf { snapshotNote.id != 0L }
                        val liveProtected = liveNote?.let {
                            vaultEnabled && it.isArchived || com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(it)
                        } == true
                        val snapshotEncrypted = com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(snapshotNote)
                        val snapshotProtected = vaultEnabled && snapshotNote.isArchived || snapshotEncrypted

                        if (!liveProtected && !snapshotProtected) {
                            safeToRestoreNotes.add(snapshotNote)
                            continue
                        }

                        // Restoring historical content must never downgrade a note's current
                        // confidentiality. Requiring the active key also makes PIN verification
                        // an invariant of the data layer rather than a UI-only convention.
                        val key = activeSubKey ?: throw SecurityException(
                            "Unlock the Secret Archive Vault before restoring protected note ${snapshotNote.id}."
                        )
                        val plaintext = if (snapshotEncrypted) {
                            when (val result = com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.tryDecryptNotePayload(original, key)) {
                                is com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.DecryptionResult.Success -> result.note.copy(id = snapshotNote.id)
                                else -> throw SecurityException(
                                    "Snapshot note ${snapshotNote.id} is encrypted with an unavailable or obsolete vault key ($result)."
                                )
                            }
                        } else {
                            snapshotNote
                        }

                        safeToRestoreNotes.add(
                            com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.encryptNotePayload(
                                plaintext.copy(isArchived = true),
                                key
                            )
                        )
                    }
                    if (safeToRestoreNotes.isNotEmpty()) {
                        noteDao.insertNotes(safeToRestoreNotes.sortedBy { it.id == 0L })
                        totalRestored += safeToRestoreNotes.size
                        Log.i(TAG, "Restored ${safeToRestoreNotes.size} notes from snapshot: ${file.name}")
                    }
                }
            }

            // 2. Restore FocusDatabase entities if provided atomically
            if (focusDb != null) {
                focusDb.withTransaction {
                    val taskIds = mutableMapOf<Long, Long>()
                    val habitIds = mutableMapOf<Long, Long>()
                    // Tasks
                    val tasksArr = root.optJSONArray("tasks")
                    if (tasksArr != null && tasksArr.length() > 0) {
                        val restoredTasks = mutableListOf<Task>()
                        for (i in 0 until tasksArr.length()) {
                            val obj = tasksArr.getJSONObject(i)
                            restoredTasks.add(
                                Task(
                                    id = obj.optLong("id", 0L),
                                    title = obj.getString("title"),
                                    details = obj.optString("details", ""),
                                    dueDate = if (obj.has("dueDate") && !obj.isNull("dueDate")) obj.optLong("dueDate") else null,
                                    isCompleted = obj.optBoolean("isCompleted", false),
                                    completedAt = if (obj.has("completedAt") && !obj.isNull("completedAt")) obj.optLong("completedAt") else null,
                                    type = try { TaskType.valueOf(obj.optString("type", "TASK")) } catch (_: Exception) { TaskType.TASK },
                                    recurrence = try { RecurrencePattern.valueOf(obj.optString("recurrence", "NONE")) } catch (_: Exception) { RecurrencePattern.NONE },
                                    isPersistent = obj.optBoolean("isPersistent", false),
                                    isPriority = obj.optBoolean("isPriority", false),
                                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                                    isTrashed = obj.optBoolean("isTrashed", false),
                                    trashedAt = if (obj.has("trashedAt") && !obj.isNull("trashedAt")) obj.optLong("trashedAt") else null,
                                    deletedAt = if (obj.has("deletedAt") && !obj.isNull("deletedAt")) obj.optLong("deletedAt") else null,
                                    subtasksJson = obj.optString("subtasksJson", "[]"),
                                    planningJson = obj.optString("planningJson", "").also { com.focusbyrj.app.data.TaskPlanning.read(it) }
                                )
                            )
                        }
                        com.focusbyrj.app.data.TaskPlanning.validateGraph(restoredTasks)
                        if (restoredTasks.isNotEmpty()) {
                            val dao = focusDb.taskDao()
                            val occupied = if (otherLineage) dao.getAllTasksList().mapTo(hashSetOf()) { it.id } else emptySet()
                            val inserted = restoredTasks.sortedBy { it.id == 0L || it.id in occupied }.map { task ->
                                val id = dao.insertTask(if (task.id in occupied) task.copy(id = 0L) else task)
                                if (task.id > 0L) taskIds[task.id] = id
                                task.copy(id = id)
                            }
                            for (task in inserted) {
                                if (task.planningJson.isNotEmpty()) {
                                    dao.updateTask(task.copy(planningJson = com.focusbyrj.app.data.TaskPlanning.remap(task.planningJson, taskIds)))
                                }
                            }
                            totalRestored += restoredTasks.size
                            Log.i(TAG, "Restored ${restoredTasks.size} tasks from snapshot")
                        }
                    }

                    // Habits
                    val habitsArr = root.optJSONArray("habits")
                    if (habitsArr != null && habitsArr.length() > 0) {
                        val restoredHabits = mutableListOf<Habit>()
                        for (i in 0 until habitsArr.length()) {
                            val obj = habitsArr.getJSONObject(i)
                            restoredHabits.add(
                                Habit(
                                    id = obj.optLong("id", 0L),
                                    title = obj.getString("title"),
                                    description = obj.optString("description", ""),
                                    iconEmoji = obj.optString("iconEmoji", "✨"),
                                    colorHex = obj.optString("colorHex", "#3B82F6"),
                                    type = try { HabitType.valueOf(obj.optString("type", "ONCE_DAILY")) } catch (_: Exception) { HabitType.ONCE_DAILY },
                                    targetPerDay = obj.optInt("targetPerDay", 1),
                                    intervalHours = obj.optInt("intervalHours", 2),
                                    intervalMinutes = obj.optInt("intervalMinutes", 0),
                                    windowStartHour = obj.optInt("windowStartHour", 8),
                                    windowStartMinute = obj.optInt("windowStartMinute", 0),
                                    windowEndHour = obj.optInt("windowEndHour", 20),
                                    windowEndMinute = obj.optInt("windowEndMinute", 0),
                                    fixedReminderHour = obj.optInt("fixedReminderHour", 9),
                                    fixedReminderMinute = obj.optInt("fixedReminderMinute", 0),
                                    isReminderEnabled = obj.optBoolean("isReminderEnabled", false),
                                    reminderSound = obj.optString("reminderSound", "default"),
                                    createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                                    isArchived = obj.optBoolean("isArchived", false),
                                    pausedAt = if (obj.isNull("pausedAt")) null else obj.optLong("pausedAt"),
                                    pauseHistoryJson = obj.optString("pauseHistoryJson", "[]"),
                        frequencyJson = obj.optString("frequencyJson", "").also { com.focusbyrj.app.data.HabitFrequency.read(it) }
                                )
                            )
                        }
                        if (restoredHabits.isNotEmpty()) {
                            val dao = focusDb.habitDao()
                            val existing = dao.getAllHabitsSync().associateBy { it.id }
                            val collisions = restoredHabits.filter { habit ->
                                existing[habit.id]?.let { otherLineage || it.createdAt != habit.createdAt } == true
                            }.mapTo(hashSetOf()) { it.id }
                            for (habit in restoredHabits.sortedBy { it.id == 0L || it.id in collisions }) {
                                val id = dao.insertHabit(if (habit.id in collisions) habit.copy(id = 0L) else habit)
                                if (habit.id > 0L) habitIds[habit.id] = id
                            }
                            totalRestored += restoredHabits.size
                            Log.i(TAG, "Restored ${restoredHabits.size} habits from snapshot")
                        }
                    }

                    // Habit Logs
                    val logsArr = root.optJSONArray("habitLogs")
                    if (logsArr != null && logsArr.length() > 0) {
                        val restoredLogs = mutableListOf<HabitLog>()
                        for (i in 0 until logsArr.length()) {
                            val obj = logsArr.getJSONObject(i)
                            restoredLogs.add(
                                HabitLog(
                                    id = obj.optLong("id", 0L),
                                    habitId = obj.getLong("habitId"),
                                    date = obj.getString("date"),
                                    completedCount = obj.optInt("completedCount", 1),
                                    targetCount = obj.optInt("targetCount", 1),
                                    lastCompletedTimestamp = if (obj.has("lastCompletedTimestamp") && !obj.isNull("lastCompletedTimestamp")) obj.getLong("lastCompletedTimestamp") else null
                                )
                            )
                        }
                        if (restoredLogs.isNotEmpty()) {
                            val dao = focusDb.habitDao()
                            for (log in restoredLogs) {
                                val habitId = habitIds[log.habitId] ?: log.habitId.takeIf {
                                    !otherLineage && dao.getHabitById(it) != null
                                } ?: continue
                                val existing = dao.getLogForHabitAndDate(habitId, log.date)
                                dao.insertOrUpdateLog(log.copy(id = existing?.id ?: 0L, habitId = habitId))
                                totalRestored++
                            }
                            Log.i(TAG, "Restored ${restoredLogs.size} habit logs from snapshot")
                        }
                    }

                    // Schedules
                    val schedulesArr = root.optJSONArray("schedules")
                    if (schedulesArr != null && schedulesArr.length() > 0) {
                        val restoredSchedules = mutableListOf<FocusSchedule>()
                        for (i in 0 until schedulesArr.length()) {
                            val obj = schedulesArr.getJSONObject(i)
                            restoredSchedules.add(
                                FocusSchedule(
                                    id = obj.optInt("id", 0),
                                    name = obj.getString("name"),
                                    startHour = obj.optInt("startHour", 9),
                                    startMinute = obj.optInt("startMinute", 0),
                                    endHour = obj.optInt("endHour", 17),
                                    endMinute = obj.optInt("endMinute", 0),
                                    daysOfWeek = obj.optString("daysOfWeek", "1,2,3,4,5"),
                                    mode = obj.optString("mode", "HARD"),
                                    restrictionMode = obj.optString("restrictionMode", "SIMPLE"),
                                    timeLimitMinutes = obj.optInt("timeLimitMinutes", 0),
                                    clickLimitCount = obj.optInt("clickLimitCount", 0),
                                    appsToBlock = obj.optString("appsToBlock", ""),
                                    isEnabled = obj.optBoolean("isEnabled", true)
                                )
                            )
                        }
                        if (restoredSchedules.isNotEmpty()) {
                            val dao = focusDb.scheduleDao()
                            val occupied = if (otherLineage) dao.getAllSchedulesSync().mapTo(hashSetOf()) { it.id } else emptySet()
                            for (schedule in restoredSchedules.sortedBy { it.id == 0 || it.id in occupied }) {
                                dao.insertSchedule(if (schedule.id in occupied) schedule.copy(id = 0) else schedule)
                            }
                            totalRestored += restoredSchedules.size
                            Log.i(TAG, "Restored ${restoredSchedules.size} schedules from snapshot")
                        }
                    }

                    // Restrictions
                    val restrictionsArr = root.optJSONArray("restrictions")
                    if (restrictionsArr != null && restrictionsArr.length() > 0) {
                        val restoredRestrictions = mutableListOf<AppRestriction>()
                        for (i in 0 until restrictionsArr.length()) {
                            val obj = restrictionsArr.getJSONObject(i)
                            restoredRestrictions.add(
                                AppRestriction(
                                    packageName = obj.getString("packageName"),
                                    appName = obj.optString("appName", "Unknown App"),
                                    isRestricted = obj.optBoolean("isRestricted", false),
                                    mode = obj.optString("mode", "HARD"),
                                    restrictionMode = obj.optString("restrictionMode", "SIMPLE"),
                                    timeLimitMinutes = obj.optInt("timeLimitMinutes", 0),
                                    clickLimitCount = obj.optInt("clickLimitCount", 0),
                                    customQuote = obj.optString("customQuote", "Is this urgent, or are you chasing cheap dopamine?")
                                )
                            )
                        }
                        if (restoredRestrictions.isNotEmpty()) {
                            val dao = focusDb.appRestrictionDao()
                            val insert = if (otherLineage) restoredRestrictions.filter { dao.getRestriction(it.packageName) == null }
                                else restoredRestrictions
                            if (insert.isNotEmpty()) dao.insertRestrictions(insert)
                            totalRestored += insert.size
                            Log.i(TAG, "Restored ${restoredRestrictions.size} restrictions from snapshot")
                        }
                    }
                    AssistantPlanningArchive.restore(context, assistantPlanning, taskIds, clean = false)
                    totalRestored += BillsStore.restore(context, bills, replace = false)
                }
            }

            if (focusDb != null) {
                try { com.focusbyrj.app.util.WorkSessionReminders.reconcileAll(context) }
                catch (_: Exception) { runCatching { com.focusbyrj.app.util.WorkSessionReminders.retry(context) } }
            }
            Result.success(totalRestored)
        } catch (e: Exception) {
            try {
                withContext(kotlinx.coroutines.NonCancellable) {
                priorNotes?.let { noteDao.replaceAllNotes(it) }
                assistantRecovery?.let { AssistantPlanningArchive.recover(context, it) }
                val editor = context.getSharedPreferences("ayva_composer", 0).edit()
                if (priorMode == null) editor.remove("mode") else editor.putString("mode", priorMode)
                check(editor.commit()) { "Could not roll back snapshot preferences" }
                }
            } catch (rollback: Exception) { e.addSuppressed(rollback) }
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Failed to restore snapshot: $snapshotPath", e)
            Result.failure(e)
        }
    }

    suspend fun restoreSnapshot(
        context: Context,
        snapshotPath: String,
        noteDao: NoteDao
    ): Result<Int> = restoreSnapshot(context, snapshotPath, noteDao, null)

    // ──────────────────────────────────────────────────────────────────────
    // Data classes
    // ──────────────────────────────────────────────────────────────────────

    data class SnapshotInfo(
        val tag: String,
        val fileName: String,
        val absolutePath: String,
        /** Timestamp from the JSON `createdAt` field (epoch ms). Falls back to file.lastModified(). */
        val createdAtMs: Long,
        val sizeBytes: Long,
        /** Number of notes captured in this snapshot (-1 if unavailable). */
        val noteCount: Int = -1,
        /** Number of tasks captured in this snapshot (-1 if unavailable or notes-only snapshot). */
        val taskCount: Int = -1
    )

    // ──────────────────────────────────────────────────────────────────────
    // Internals
    // ──────────────────────────────────────────────────────────────────────

    internal fun writeAtomically(file: File, content: String) = EncryptedSnapshotFile.write(file, content)

    internal fun readAtomically(file: File): String = EncryptedSnapshotFile.read(file)

    private fun ensureDir(context: Context, relPath: String): File {
        val dir = File(context.filesDir, relPath)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private suspend fun captureSnapshot(context: Context, notes: NoteDao, focus: FocusDatabase?): Pair<Int, String> {
        suspend fun read(): Pair<Int, String> {
            val rows = notes.getAllNotesList()
            return rows.size to buildMultiTableSnapshot(rows, focus, context)
        }
        return if (focus == null) read() else focus.withTransaction { read() }
    }

    private suspend fun buildMultiTableSnapshot(
        notes: List<NoteEntity>,
        focusDb: FocusDatabase?,
        context: Context? = null
    ): String {
        val root = JSONObject().apply {
            put("snapshotVersion", 3)
            put("cryptoVersion", "aes-256-gcm-v1")
            put("createdAt", System.currentTimeMillis())
            put("noteCount", notes.size)
            if (context != null && focusDb != null) {
                put("bills", BillsStore.export(context))
                try { put("assistantPlanning", AssistantPlanningArchive.export(context)) }
                catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    put("assistantPlanningRecovery", AssistantPlanningArchive.localDamagedRecovery(context))
                }
            }
            put("completeness", "METADATA_ONLY")
            put("includesMediaBytes", false)
            if (context != null) {
                put("vaultKeyVersion", com.focusbyrj.app.data.note.ArchiveVaultSecurity.getVaultDataKeyVersion(context))
                put("noteLineage", noteLineage(context))
                put("vaultStatus", com.focusbyrj.app.data.note.ArchiveVaultSecurity.getVaultStatus(context).name)
            }
            
            val notesArr = JSONArray()
            notes.forEach { note ->
                notesArr.put(JSONObject().apply {
                    put("id", note.id)
                    put("title", note.title)
                    put("content", note.content)
                    put("isChecklist", note.isChecklist)
                    put("checklistJson", note.checklistJson)
                    put("labelsJson", note.labelsJson)
                    put("imageUrisJson", note.imageUrisJson)
                    put("audioUrisJson", note.audioUrisJson)
                    put("colorKey", note.colorKey)
                    put("fontKey", note.fontKey)
                    put("isPinned", note.isPinned)
                    put("isArchived", note.isArchived)
                    put("isTrashed", note.isTrashed)
                    put("createdAt", note.createdAt)
                    put("updatedAt", note.updatedAt)
                    put("sortPosition", note.sortPosition)
                    put("legacyArticleMetadata", note.legacyArticleMetadata)
                    if (note.trashedAt != null) put("trashedAt", note.trashedAt)
                    if (note.deletedAt != null) put("deletedAt", note.deletedAt)
                })
            }
            put("notes", notesArr)

            if (focusDb != null) {
                // Tasks
                val tasks = focusDb.taskDao().getAllTasksList()
                put("taskCount", tasks.size)
                val tasksArr = JSONArray()
                tasks.forEach { t ->
                    tasksArr.put(JSONObject().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("details", t.details)
                        if (t.dueDate != null) put("dueDate", t.dueDate)
                        put("isCompleted", t.isCompleted)
                        if (t.completedAt != null) put("completedAt", t.completedAt)
                        put("type", t.type.name)
                        put("recurrence", t.recurrence.name)
                        put("isPersistent", t.isPersistent)
                        put("isPriority", t.isPriority)
                        put("updatedAt", t.updatedAt)
                        put("isTrashed", t.isTrashed)
                        if (t.trashedAt != null) put("trashedAt", t.trashedAt)
                        if (t.deletedAt != null) put("deletedAt", t.deletedAt)
                        put("subtasksJson", t.subtasksJson)
                        put("planningJson", t.planningJson)
                    })
                }
                put("tasks", tasksArr)

                // Habits
                val habits = focusDb.habitDao().getAllHabitsSync()
                put("habitCount", habits.size)
                val habitsArr = JSONArray()
                habits.forEach { h ->
                    habitsArr.put(JSONObject().apply {
                        put("id", h.id)
                        put("title", h.title)
                        put("description", h.description)
                        put("iconEmoji", h.iconEmoji)
                        put("colorHex", h.colorHex)
                        put("type", h.type.name)
                        put("targetPerDay", h.targetPerDay)
                        put("intervalHours", h.intervalHours)
                        put("intervalMinutes", h.intervalMinutes)
                        put("windowStartHour", h.windowStartHour)
                        put("windowStartMinute", h.windowStartMinute)
                        put("windowEndHour", h.windowEndHour)
                        put("windowEndMinute", h.windowEndMinute)
                        put("fixedReminderHour", h.fixedReminderHour)
                        put("fixedReminderMinute", h.fixedReminderMinute)
                        put("isReminderEnabled", h.isReminderEnabled)
                        put("reminderSound", h.reminderSound)
                        put("createdAt", h.createdAt)
                        put("isArchived", h.isArchived)
                        put("pausedAt", h.pausedAt ?: org.json.JSONObject.NULL)
                        put("pauseHistoryJson", h.pauseHistoryJson)
                        put("frequencyJson", h.frequencyJson)
                    })
                }
                put("habits", habitsArr)

                // Habit Logs
                val habitLogs = focusDb.habitDao().getAllLogsSync()
                put("habitLogCount", habitLogs.size)
                val habitLogsArr = JSONArray()
                habitLogs.forEach { l ->
                    habitLogsArr.put(JSONObject().apply {
                        put("id", l.id)
                        put("habitId", l.habitId)
                        put("date", l.date)
                        put("completedCount", l.completedCount)
                        put("targetCount", l.targetCount)
                        if (l.lastCompletedTimestamp != null) put("lastCompletedTimestamp", l.lastCompletedTimestamp)
                    })
                }
                put("habitLogs", habitLogsArr)

                // Schedules
                val schedules = focusDb.scheduleDao().getAllSchedulesSync()
                put("scheduleCount", schedules.size)
                val schedulesArr = JSONArray()
                schedules.forEach { s ->
                    schedulesArr.put(JSONObject().apply {
                        put("id", s.id)
                        put("name", s.name)
                        put("startHour", s.startHour)
                        put("startMinute", s.startMinute)
                        put("endHour", s.endHour)
                        put("endMinute", s.endMinute)
                        put("daysOfWeek", s.daysOfWeek)
                        put("mode", s.mode)
                        put("restrictionMode", s.restrictionMode)
                        put("timeLimitMinutes", s.timeLimitMinutes)
                        put("clickLimitCount", s.clickLimitCount)
                        put("appsToBlock", s.appsToBlock)
                        put("isEnabled", s.isEnabled)
                    })
                }
                put("schedules", schedulesArr)

                // Restrictions
                val restrictions = focusDb.appRestrictionDao().getAllRestrictionsSync()
                put("restrictionCount", restrictions.size)
                val restrictionsArr = JSONArray()
                restrictions.forEach { r ->
                    restrictionsArr.put(JSONObject().apply {
                        put("packageName", r.packageName)
                        put("appName", r.appName)
                        put("isRestricted", r.isRestricted)
                        put("mode", r.mode)
                        put("restrictionMode", r.restrictionMode)
                        put("timeLimitMinutes", r.timeLimitMinutes)
                        put("clickLimitCount", r.clickLimitCount)
                        put("customQuote", r.customQuote)
                    })
                }
                put("restrictions", restrictionsArr)
            }
        }
        return root.toString()
    }

    private fun rotateSnapshots(dir: File, prefix: String, limit: Int, written: File) {
        val files = dir.listFiles { file -> file.isFile && file.name.startsWith(prefix) }
            ?.sortedBy { it.lastModified() } ?: return
        val excess = files.size - limit
        if (excess <= 0) return
        val kept = protectedInputs + written.canonicalFile
        var removed = 0
        for (old in files) {
            if (old.canonicalFile !in kept && old.delete()) {
                Log.d(TAG, "Rotated old recovery snapshot: ${old.name}")
                if (++removed == excess) break
            }
        }
    }
}
