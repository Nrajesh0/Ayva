package com.focusbyrj.app.util.backup

import android.content.Context
import android.database.Cursor
import android.util.Base64
import androidx.core.util.AtomicFile
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.data.note.ArchiveVaultSecurity
import com.focusbyrj.app.data.note.NoteDatabase
import com.focusbyrj.app.data.bills.BillsStore
import com.focusbyrj.app.service.BillReminders
import com.focusbyrj.app.util.assistant.AssistantPlanningArchive
import com.focusbyrj.app.data.note.LatestNotesCache
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Device-bound, authenticated before-state. It is retained until all stores commit. */
internal object RestoreJournal {
    private const val NAME = "restore_before_state.enc"
    private const val MARKER = "restore_committed"
    internal var checkpointHook: ((String) -> Unit)? = null
    fun checkpoint(phase: String) { checkpointHook?.invoke(phase) }
    private fun databases(app: FocusApplication, drillOnly: Boolean = false): List<RoomDatabase> = if (drillOnly)
        listOf(com.focusbyrj.app.data.drill.DrillDatabase.getDatabase(app)) else listOf(
        NoteDatabase.getInstance(app), app.database,
        com.focusbyrj.app.data.drill.DrillDatabase.getDatabase(app), app.vocabDatabase,
        com.focusbyrj.app.data.chat.AyvaChatDatabase.getDatabase(app))
    private fun journal(context: Context) = File(context.filesDir, NAME)
    private fun marker(context: Context) = AtomicFile(File(context.filesDir, MARKER))

    suspend fun <T> consistent(context: Context, block: suspend () -> T): T = MaintenanceGate.exclusively {
        recoverLocked(context.applicationContext)
        block()
    }

    suspend fun <T> mutate(context: Context, invalidateDrills: Boolean = false, portableRestore: Boolean = false, vaultChange: Boolean = false, block: suspend () -> Result<T>): Result<T> =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            val activity = if (portableRestore) BackupActivityLog.begin(context, BackupActivityLog.Operation.PORTABLE_RESTORE) else null
            var outcome = BackupActivityLog.Outcome.INTERRUPTED
            try {
                mutateLocked(context, invalidateDrills = invalidateDrills, portableRestore = portableRestore,
                    activityId = activity, vaultChange = vaultChange, block = block).also { result ->
                    outcome = if (result.isSuccess) BackupActivityLog.Outcome.COMPLETED else BackupActivityLog.Outcome.FAILED
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                outcome = BackupActivityLog.Outcome.FAILED
                Result.failure(error)
            } finally {
                BackupActivityLog.finish(context, activity, outcome)
            }
        }

    suspend fun <T> mutateDrill(context: Context, sessionId: String, block: suspend () -> Result<T>): Result<T> = try {
        mutateLocked(context, true, sessionId, block = block)
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        Result.failure(error)
    }

    private suspend fun <T> mutateLocked(context: Context, drillOnly: Boolean = false, drillSessionId: String? = null,
                                       invalidateDrills: Boolean = false, portableRestore: Boolean = false,
                                       activityId: java.util.UUID? = null, vaultChange: Boolean = false, block: suspend () -> Result<T>): Result<T> = MaintenanceGate.exclusively {
        val app = context.applicationContext
        recoverLocked(app)
        if (drillOnly) requireNotNull(drillSessionId).also { java.util.UUID.fromString(it) }
        if (portableRestore) RestoreNotice.outcome(app, "applying")
        BackupProgress.report("Saving recovery point")
        val before = try {
            capture(app, drillOnly, drillSessionId, vaultChange).put("portableRestore", portableRestore).put("vaultChange", vaultChange)
                .apply { if (activityId != null) put("activityId", activityId.toString()) }
        } catch (error: Exception) {
            if (portableRestore && error !is kotlinx.coroutines.CancellationException)
                runCatching { RestoreNotice.outcome(app, "apply_failed") }
            throw error
        }
        MaintenanceGate.requireRecovery()
        var committedResult: Result<T>? = null
        try {
            EncryptedSnapshotFile.write(journal(app), before.toString())
            checkpoint("journal_written")
            BackupProgress.report("Checking recovery point")
            check(EncryptedSnapshotFile.read(journal(app)) == before.toString()) { "Restore recovery journal verification failed" }
            checkpoint("prepared")
            val result = block()
            if (result.isFailure) {
                BackupProgress.report("Recovering previous data")
                withContext(NonCancellable) { recoverLocked(app) }
            } else {
                if (!drillOnly && !vaultChange) {
                    com.focusbyrj.app.data.note.NotesStorageVersion.replaced()
                    com.focusbyrj.app.data.drill.DrillSessionRepository.invalidateCache()
                }
                checkpoint("before_commit")
                val completedJournal = JSONObject(EncryptedSnapshotFile.read(journal(app)))
                val media = completedJournal.optJSONArray("ownedMedia")
                if (media != null) for (index in 0 until media.length()) {
                    check(File(media.getJSONObject(index).getString("destination")).isFile) {
                        "A restored attachment is missing. The previous data will be recovered."
                    }
                }
                val output = marker(app).startWrite()
                try { output.write(before.getString("id").toByteArray()); output.fd.sync(); marker(app).finishWrite(output) }
                catch (error: Throwable) { marker(app).failWrite(output); throw error }
                check(marker(app).openRead().use { it.readBytes().decodeToString() } == before.getString("id"))
                committedResult = result
                BackupActivityLog.finish(app, activityId, BackupActivityLog.Outcome.COMPLETED)
                if (invalidateDrills) com.focusbyrj.app.data.drill.DrillSessionRepository.invalidateAfterRestore()
                checkpoint("committed")
                cleanOwnedMedia(app, completedJournal, true)
                if (portableRestore) {
                    com.focusbyrj.app.util.LicenseManager.init(app)
                    com.focusbyrj.app.util.CustomCategoryManager.init(app)
                    com.focusbyrj.app.util.AppThemeManager.init(app)
                    com.focusbyrj.app.util.StreakManager.init(app)
                }
                if (portableRestore) RestoreNotice.outcome(app, "completed", completedJournal.optString("restoreSummary"))
                cleanup(app, completedJournal)
            }
            result
        } catch (error: Exception) {
            BackupProgress.report("Recovering previous data")
            try { withContext(NonCancellable) { recoverLocked(app) } }
            catch (recovery: Exception) {
                MaintenanceGate.requireRecovery()
                throw IllegalStateException("Restore recovery is pending. Restart Run; your encrypted recovery journal has been retained.", recovery)
            }
            if (error !is kotlinx.coroutines.CancellationException) {
                committedResult?.let { return@exclusively it }
            }
            throw error
        } catch (error: Throwable) {
            // VM termination / fatal errors leave the durable journal for startup recovery.
            MaintenanceGate.requireRecovery()
            throw error
        }
    }

    /** Called before startup managers/workers and before any new maintenance operation. */
    suspend fun recover(context: Context) {
        val file = journal(context)
        if (!file.exists() && !File(file.path + ".bak").exists()) return
        MaintenanceGate.exclusively { recoverLocked(context.applicationContext, announce = true) }
    }

    private fun cleanup(context: Context, root: JSONObject) {
        val file = journal(context)
        AtomicFile(file).delete()
        check(listOf(file, File(file.path + ".bak"), File(file.path + ".new")).none { it.exists() }) {
            "Recovery journal cleanup is pending; commit marker retained"
        }
        // Delete journal before marker: a kill here must never turn a committed restore into rollback.
        if (root.optBoolean("vaultChange")) File(context.filesDir, "vault_change_" + UUID.fromString(root.getString("id"))).deleteRecursively()
        marker(context).delete()
        MaintenanceGate.recovered()
        if (root.has("bills")) runCatching { BillReminders.afterRestore(context) }
    }

    private suspend fun recoverLocked(app: Context, announce: Boolean = false) {
        val file = journal(app)
        if (!file.exists() && !File(file.path + ".bak").exists()) { marker(app).delete(); MaintenanceGate.recovered(); return }
        MaintenanceGate.requireRecovery()
        MaintenanceGate.reportProgress("Recovering previous data")
        val root = JSONObject(EncryptedSnapshotFile.read(file))
        require(root.getInt("version") == 1)
        val activityId = root.optString("activityId").takeIf { it.isNotBlank() }
            ?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
        val committed = runCatching { marker(app).openRead().use { it.readBytes().decodeToString() } }.getOrNull()
        if (committed == root.getString("id")) {
            BackupActivityLog.finish(app, activityId, BackupActivityLog.Outcome.COMPLETED)
            cleanOwnedMedia(app, root, true)
            if (root.optBoolean("portableRestore")) {
                RestoreNotice.outcome(app, "completed", JSONObject(EncryptedSnapshotFile.read(journal(app))).optString("restoreSummary"))
                if (announce) RestoreNotice.publish(app, "Restore completed", "Your restore finished before the app closed. Do not import copies again unless you want more copies." + root.optString("restoreSummary"))
            }
            cleanup(app, root); return
        }
        val drillOnly = root.optBoolean("drillOnly", false)
        val drillSessionId = if (drillOnly) root.optString("drillSessionId", "").takeIf { it.isNotBlank() } else null
        drillSessionId?.let { java.util.UUID.fromString(it) }
        val vaultChange = root.optBoolean("vaultChange")
        val dbs = if (vaultChange) listOf(NoteDatabase.getInstance(app)) else databases(app as FocusApplication, drillOnly)
        val interruptedTasks = if (drillOnly || vaultChange) emptyList() else (app as FocusApplication).database.taskDao().getAllTasksList()
        val interruptedHabits = if (drillOnly || vaultChange) emptyList() else (app as FocusApplication).database.habitDao().getAllHabitsSync()
        val stored = root.getJSONArray("databases")
        require(stored.length() == dbs.size)
        // The journal is authenticated local data, never an imported SQL program.
        dbs.forEachIndexed { index, room ->
            val snapshot = stored.getJSONObject(index)
            room.withTransaction {
                val db = room.openHelper.writableDatabase
                val oldFocus = room is com.focusbyrj.app.data.FocusDatabase &&
                    snapshot.getInt("schema") == 16 && db.version == 17 && !drillOnly
                require(db.version == snapshot.getInt("schema") || oldFocus) { "Recovery schema changed; preserving journal" }
                db.execSQL("PRAGMA defer_foreign_keys = ON")
                val tables = snapshot.getJSONArray("tables")
                val known = tableNames(room).toSet()
                if (oldFocus) {
                    val storedNames = (0 until tables.length()).mapTo(hashSetOf()) { tables.getJSONObject(it).getString("name") }
                    require(storedNames == known - "earned_rewards") { "Recovery tables changed; preserving journal" }
                    db.execSQL("DELETE FROM earned_rewards")
                }
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i).getString("name")
                    require(table in known)
                    if (drillSessionId != null) {
                        require(table == "drill_sessions")
                        db.execSQL("DELETE FROM ${quote(table)} WHERE sessionId = ?", arrayOf(drillSessionId))
                    } else db.execSQL("DELETE FROM ${quote(table)}")
                }
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i)
                    val columns = table.getJSONArray("columns")
                    val rows = table.getJSONArray("rows")
                    val names = (0 until columns.length()).joinToString(",") { quote(columns.getString(it)) }
                    val sql = "INSERT INTO ${quote(table.getString("name"))} ($names) VALUES (${(0 until columns.length()).joinToString(",") { "?" }})"
                    for (r in 0 until rows.length()) {
                        val row = rows.getJSONArray(r)
                        val args = Array<Any?>(columns.length()) { c -> decode(row.getJSONArray(c)) }
                        db.execSQL(sql, args)
                    }
                }
                if (oldFocus) com.focusbyrj.app.data.FocusDatabase.seedLegacyRewards(db)
            }
        }
        val prefs = root.getJSONObject("preferences")
        prefs.keys().forEach { name ->
            require(!name.contains('/') && !name.contains('\\'))
            val editor = app.getSharedPreferences(name, 0).edit().clear()
            val values = prefs.getJSONObject(name)
            values.keys().forEach { key ->
                val typed = values.getJSONArray(key)
                when (typed.getString(0)) {
                    "b" -> editor.putBoolean(key, typed.getBoolean(1))
                    "i" -> editor.putInt(key, typed.getInt(1))
                    "l" -> editor.putLong(key, typed.getLong(1))
                    "f" -> editor.putFloat(key, typed.getDouble(1).toFloat())
                    "s" -> editor.putString(key, typed.getString(1))
                    "set" -> editor.putStringSet(key, typed.getJSONArray(1).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                }
            }
            check(editor.commit()) { "Preference recovery failed" }
        }
        if (vaultChange) {
            restorePinSnapshots(app, root)
            ArchiveVaultSecurity.lockVault()
            LatestNotesCache.clear()
            cleanup(app, root)
            return
        }
        if (!drillOnly) {
        val focusApp = app as FocusApplication
        val files = root.getJSONObject("assistant")
        val bytes = files.keys().asSequence().associateWith { name ->
            if (files.isNull(name)) null else Base64.decode(files.getString(name), Base64.NO_WRAP)
        }
        AssistantPlanningArchive.recover(focusApp, AssistantPlanningArchive.Recovery(bytes))
        if (root.has("bills")) BillsStore.recover(app, root.optJSONObject("bills"))
        ArchiveVaultSecurity.lockVault()
        LatestNotesCache.clear()
        com.focusbyrj.app.data.drill.DrillSessionRepository.invalidateCache()
        // Derived schedules and caches must agree with the recovered stores as well.
        runCatching {
            interruptedTasks.forEach { com.focusbyrj.app.util.TaskReminderHelper.cancelReminder(app, it) }
            interruptedHabits.forEach { com.focusbyrj.app.util.HabitAlarmScheduler.cancelHabitReminder(app, it.id) }
            focusApp.database.taskDao().getAllTasksList().filter { !it.isCompleted && !it.isTrashed }.forEach {
                com.focusbyrj.app.util.TaskReminderHelper.scheduleReminder(app, it)
            }
            focusApp.database.habitDao().getAllHabitsSync().forEach { com.focusbyrj.app.util.HabitAlarmScheduler.scheduleHabitReminder(app, it) }
            com.focusbyrj.app.util.WorkSessionReminders.reconcileAll(app)
        }.onFailure { runCatching { com.focusbyrj.app.util.WorkSessionReminders.retry(app) } }
        }
        com.focusbyrj.app.data.drill.DrillSessionRepository.invalidateCache()
        if (!drillOnly) com.focusbyrj.app.util.ReminderPrivacy.refreshActive(app)
        runCatching { com.focusbyrj.app.util.FocusEconomyManager.init(app) }
        if (!drillOnly) runCatching { com.focusbyrj.app.util.FocusStatsManager.init(app) }
        if (!drillOnly) runCatching { com.focusbyrj.app.util.BubbleChatManager.reloadAfterRestore(app) }
        runCatching { com.focusbyrj.app.util.AptitudeManager.init(app) }
        runCatching { com.focusbyrj.app.util.DailyQuestManager.init(app) }
        if (!drillOnly) runCatching {
            com.focusbyrj.app.service.DailySummaryReceiver.scheduleDailySummaries(app)
            com.focusbyrj.app.service.AptitudeReminderReceiver.scheduleDrillReminders(app)
        }.onFailure { RestoreRefreshWorker.enqueue(app) }
        cleanOwnedMedia(app, root, false)
        if (root.optBoolean("portableRestore")) {
            RestoreNotice.outcome(app, "recovered")
            if (announce) RestoreNotice.publish(app, "Interrupted restore recovered", "Your previous records were recovered. Imported files from the interrupted restore were removed. Choose the backup again to retry; nothing resumes automatically.")
        }
        BackupActivityLog.finish(app, activityId, BackupActivityLog.Outcome.RECOVERED)
        checkpoint("recovered")
        cleanup(app, root)
    }

    /** Called before creating any operation-owned destination or temporary file. */
    fun registerMedia(context: Context, files: List<Pair<File, File>>) {
        check(MaintenanceGate.requiresDurableCommit)
        files.forEach { (destination, temporary) -> check(!destination.exists() && !temporary.exists()) { "Restore attachment destination already exists" } }
        val root = JSONObject(EncryptedSnapshotFile.read(journal(context)))
        val media = root.optJSONArray("ownedMedia") ?: JSONArray().also { root.put("ownedMedia", it) }
        files.forEach { (destination, temporary) -> media.put(JSONObject().put("destination", destination.canonicalPath).put("temporary", temporary.canonicalPath)) }
        EncryptedSnapshotFile.write(journal(context), root.toString())
    }

    fun recordRestoreResult(context: Context, metadata: BackupRestoreManager.BackupMetadata) {
        val root = JSONObject(EncryptedSnapshotFile.read(journal(context)))
        root.put("restoreSummary", "\n${metadata.noteCount} notes · ${metadata.taskCount} tasks. " + metadata.warnings.joinToString(" "))
        EncryptedSnapshotFile.write(journal(context), root.toString())
    }

    /** Keep the original encrypted bytes until the PIN change has a durable commit marker. */
    fun preservePinSnapshot(context: Context, file: File) {
        val root = JSONObject(EncryptedSnapshotFile.read(journal(context)))
        check(root.getBoolean("vaultChange"))
        val directory = File(context.filesDir, "vault_change_" + UUID.fromString(root.getString("id")))
        val copy = File(directory, file.relativeTo(context.filesDir).path)
        check(copy.parentFile!!.mkdirs() || copy.parentFile!!.isDirectory)
        copy.outputStream().use { out ->
            file.inputStream().use { it.copyTo(out) }
            out.fd.sync()
        }
        val paths = root.optJSONArray("pinSnapshots") ?: JSONArray().also { root.put("pinSnapshots", it) }
        paths.put(file.relativeTo(context.filesDir).path)
        EncryptedSnapshotFile.write(journal(context), root.toString())
    }

    private fun restorePinSnapshots(context: Context, root: JSONObject) {
        val directory = File(context.filesDir, "vault_change_" + UUID.fromString(root.getString("id")))
        val paths = root.optJSONArray("pinSnapshots") ?: JSONArray()
        for (i in 0 until paths.length()) {
            val path = paths.getString(i)
            val target = File(context.filesDir, path).canonicalFile
            require(target.parentFile in listOf(File(context.filesDir, "auto_backups"), File(context.filesDir, "auto_backups/pre_op")).map { it.canonicalFile })
            val atomic = AtomicFile(target)
            val out = atomic.startWrite()
            try {
                File(directory, path).inputStream().use { it.copyTo(out) }
                out.fd.sync()
                atomic.finishWrite(out)
            } catch (error: Throwable) { atomic.failWrite(out); throw error }
        }
    }

    private fun cleanOwnedMedia(context: Context, root: JSONObject, committed: Boolean) {
        val media = root.optJSONArray("ownedMedia") ?: return
        for (i in 0 until media.length()) {
            val item = media.getJSONObject(i)
            val destination = File(item.getString("destination")).canonicalFile
            val temporary = File(item.getString("temporary")).canonicalFile
            require(listOf("keep_images", "keep_audio", "keep_drawings").any { destination.parentFile == File(context.filesDir, it).canonicalFile })
            require(Regex("import_[a-f0-9-]{36}\\.[a-z0-9]{1,10}").matches(destination.name))
            require(temporary.parentFile == destination.parentFile && temporary.name.startsWith(".${destination.name}.") && temporary.name.endsWith(".restore"))
            val targets = if (committed) listOf(temporary) else listOf(temporary, destination)
            targets.forEach { file -> check(!file.exists() || file.delete()) { "Restore attachment recovery is pending. Keep your backup and restart." } }
        }
    }

    private fun quote(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
    private fun tableNames(room: RoomDatabase): List<String> = room.openHelper.writableDatabase.query(
        "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata','room_master_table') ORDER BY name"
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private suspend fun capture(app: Context, drillOnly: Boolean, drillSessionId: String?, vaultChange: Boolean): JSONObject {
        val data = JSONArray()
        for (room in if (vaultChange) listOf(NoteDatabase.getInstance(app)) else databases(app as FocusApplication, drillOnly)) {
            room.withTransaction {
                val tables = JSONArray()
                tableNames(room).forEach { name ->
                    val db = room.openHelper.writableDatabase
                    val cursor = if (drillSessionId != null) {
                        require(drillOnly && name == "drill_sessions")
                        db.query("SELECT * FROM ${quote(name)} WHERE sessionId = ?", arrayOf(drillSessionId))
                    } else db.query("SELECT * FROM ${quote(name)}")
                    cursor.use { cursor ->
                        val rows = JSONArray()
                        while (cursor.moveToNext()) {
                            val row = JSONArray()
                            for (c in 0 until cursor.columnCount) row.put(when (cursor.getType(c)) {
                                Cursor.FIELD_TYPE_NULL -> JSONArray().put("n")
                                Cursor.FIELD_TYPE_INTEGER -> JSONArray().put("l").put(cursor.getLong(c))
                                Cursor.FIELD_TYPE_FLOAT -> JSONArray().put("d").put(cursor.getDouble(c))
                                Cursor.FIELD_TYPE_BLOB -> JSONArray().put("x").put(Base64.encodeToString(cursor.getBlob(c), Base64.NO_WRAP))
                                else -> JSONArray().put("s").put(cursor.getString(c))
                            })
                            rows.put(row)
                        }
                        tables.put(JSONObject().put("name", name).put("columns", JSONArray(cursor.columnNames.toList())).put("rows", rows))
                    }
                }
                data.put(JSONObject().put("schema", room.openHelper.writableDatabase.version).put("tables", tables))
            }
        }
        val names = if (vaultChange) listOf(ArchiveVaultSecurity.PREFS_NAME) else if (drillOnly) listOf("focus_economy_prefs", "aptitude_economy_prefs", "daily_learning_quests_prefs") else (File(app.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty()
            .filter { it.name.endsWith(".xml") }.map { it.name.removeSuffix(".xml") } +
            BackupRestoreManager.recoveryPreferenceNames() + (app as FocusApplication).openedPreferenceNames).distinct()
        val prefs = JSONObject()
        names.forEach { name ->
            val values = JSONObject()
            app.getSharedPreferences(name, 0).all.forEach { (key, value) ->
                val pair = when (value) {
                    is Boolean -> JSONArray().put("b").put(value)
                    is Int -> JSONArray().put("i").put(value)
                    is Long -> JSONArray().put("l").put(value)
                    is Float -> JSONArray().put("f").put(value)
                    is String -> JSONArray().put("s").put(value)
                    is Set<*> -> JSONArray().put("set").put(JSONArray(value.toList()))
                    else -> null
                }
                pair?.let { values.put(key, it) }
            }
            prefs.put(name, values)
        }
        val assistant = JSONObject()
        if (!drillOnly && !vaultChange) AssistantPlanningArchive.captureRecovery(app as FocusApplication).bytes.forEach { (name, bytes) -> assistant.put(name, bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: JSONObject.NULL) }
        return JSONObject().put("version", 1).put("id", UUID.randomUUID().toString())
            .put("drillOnly", drillOnly).put("databases", data).put("preferences", prefs).put("assistant", assistant)
            .apply {
                if (drillSessionId != null) put("drillSessionId", drillSessionId)
                if (!drillOnly && !vaultChange) put("bills", BillsStore.recovery(app) ?: JSONObject.NULL)
            }
    }
    private fun decode(value: JSONArray): Any? = when (value.getString(0)) {
        "n" -> null; "l" -> value.getLong(1); "d" -> value.getDouble(1)
        "x" -> Base64.decode(value.getString(1), Base64.NO_WRAP); else -> value.getString(1)
    }
}
