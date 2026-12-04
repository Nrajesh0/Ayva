/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.data.note

import android.util.Log
import com.focusbyrj.app.util.backup.DataSafetyManager
import com.focusbyrj.app.util.crypto.VaultPayloadEncryptor
import com.focusbyrj.app.util.crypto.VaultArchiveDeposit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class NoteRepository(
    private val noteDao: NoteDao,
    private val context: android.content.Context? = null
) {

    private val TAG = "NoteRepository"

    fun getActiveNotes(): Flow<List<NoteEntity>> = noteDao.getAllActiveNotes()


    fun getArchivedNotes(): Flow<List<NoteEntity>> = noteDao.getArchivedNotes()
        .map { notes ->
            notes.map { note ->
                if (VaultPayloadEncryptor.isVaultEncrypted(note)) {
                    VaultPayloadEncryptor.decryptNotePayload(note)
                } else {
                    note
                }
            }
        }

    fun getTrashedNotes(): Flow<List<NoteEntity>> = noteDao.getTrashedNotes()
        .map { notes ->
            notes.map { note ->
                if (VaultPayloadEncryptor.isVaultEncrypted(note)) {
                    VaultPayloadEncryptor.decryptNotePayload(note)
                } else {
                    note
                }
            }
        }

    fun searchNotes(query: String): Flow<List<NoteEntity>> = noteDao.searchNotes(query)

    fun getNoteById(id: Long): Flow<NoteEntity?> = noteDao.getNoteById(id)
        .map { note ->
            if (note != null && VaultPayloadEncryptor.isVaultEncrypted(note)) {
                VaultPayloadEncryptor.decryptNotePayload(note)
            } else {
                note
            }
        }

    suspend fun getNoteByIdSync(id: Long): NoteEntity? {
        val note = noteDao.getNoteByIdSync(id)
        return if (note != null && VaultPayloadEncryptor.isVaultEncrypted(note)) {
            VaultPayloadEncryptor.decryptNotePayload(note)
        } else {
            note
        }
    }

    sealed class SaveResult {
        data class Saved(val id: Long, val updatedAt: Long = 0L) : SaveResult()
        data class Locked(val message: String) : SaveResult()
        data class StorageUnavailable(val cause: Throwable) : SaveResult()
        data class Conflict(val message: String) : SaveResult()
        data class Corrupt(val message: String, val cause: Throwable? = null) : SaveResult()
        data class Failure(val message: String, val cause: Throwable? = null) : SaveResult()
    }

    suspend fun saveNoteResult(note: NoteEntity, expectedUpdatedAt: Long? = note.updatedAt.takeIf { note.id > 0L }): SaveResult {
        return try {
            if (note.isArchived && !VaultPayloadEncryptor.isVaultEncrypted(note)) {
                com.focusbyrj.app.util.backup.MaintenanceGate.shared {
                    val vaultKey = ArchiveVaultSecurity.getActiveVaultSubKey()
                    try {
                        if (vaultKey == null && context != null &&
                            ArchiveVaultSecurity.getVaultStatus(context) == ArchiveVaultSecurity.VaultStatus.ENABLED
                        ) return@shared SaveResult.Locked("Cannot save archived note in plaintext: Secret Archive Vault is enabled and locked.")
                        val entityToSave = try {
                            VaultPayloadEncryptor.encryptNotePayload(note, vaultKey, context)
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            return@shared SaveResult.Corrupt("Failed to encrypt vault note payload", e)
                        }
                        doSaveEntity(entityToSave, expectedUpdatedAt, vaultKey)
                    } finally {
                        vaultKey?.fill(0)
                    }
                }
            } else {
                doSaveEntity(note, expectedUpdatedAt)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: android.database.sqlite.SQLiteFullException) {
            Log.e(TAG, "Storage full in saveNoteResult", e)
            SaveResult.StorageUnavailable(e)
        } catch (e: Exception) {
            Log.e(TAG, "Error in saveNoteResult", e)
            SaveResult.Failure(e.message ?: "Failed to save note", e)
        }
    }

    private suspend fun doSaveEntity(entity: NoteEntity, expectedUpdatedAt: Long?, vaultKey: ByteArray? = null): SaveResult {
        return if (entity.id == 0L) {
            val newId = noteDao.insertNote(entity)
            if (newId <= 0L) {
                SaveResult.Failure("Failed to insert note into database")
            } else {
                SaveResult.Saved(newId, entity.updatedAt)
            }
        } else if (expectedUpdatedAt != null) {
            val saved = noteDao.compareAndSave(entity, expectedUpdatedAt, vaultKey)
            if (saved == null && noteDao.getNoteByIdSync(entity.id) == null) SaveResult.Failure("Note ${entity.id} was not found to update")
            else if (saved == null) SaveResult.Conflict("This note changed elsewhere. Your draft is retained; reopen the latest note before merging changes.")
            else SaveResult.Saved(saved.id, saved.updatedAt)
        } else {
            val rows = noteDao.updateNote(entity)
            if (rows <= 0) {
                SaveResult.Failure("Note ${entity.id} was not found to update")
            } else {
                SaveResult.Saved(entity.id, noteDao.getNoteByIdSync(entity.id)!!.updatedAt)
            }
        }
    }

    suspend fun saveNote(note: NoteEntity): Long {
        return when (val result = saveNoteResult(note)) {
            is SaveResult.Saved -> result.id
            is SaveResult.Locked -> throw IllegalStateException(result.message)
            is SaveResult.StorageUnavailable -> throw result.cause
            is SaveResult.Corrupt -> throw IllegalStateException(result.message, result.cause)
            is SaveResult.Conflict -> throw IllegalStateException(result.message)
            is SaveResult.Failure -> throw IllegalStateException(result.message, result.cause)
        }
    }

    suspend fun updateNoteOrder(id: Long, updatedAt: Long) {
        try {
            noteDao.updateNoteOrder(id, updatedAt)
        } catch (e: Exception) {
            Log.e(TAG, "Error in updateNoteOrder", e)
        }
    }

    suspend fun deletePermanently(note: NoteEntity) {
        val key = ArchiveVaultSecurity.getActiveVaultSubKey()
        try {
            check(noteDao.deleteReviewed(note.id, note.updatedAt, note.trashedAt, note.createdAt, key) == 1) {
                "Trash changed. Review the notes again."
            }
        } finally {
            key?.fill(0)
        }
    }

    suspend fun togglePin(id: Long, currentPinned: Boolean) {
        try {
            noteDao.updatePinStatus(id, !currentPinned)
        } catch (e: Exception) {
            Log.e(TAG, "Error in togglePin", e)
        }
    }

    suspend fun setPinned(id: Long, isPinned: Boolean) {
        try {
            noteDao.updatePinStatus(id, isPinned)
        } catch (e: Exception) {
            Log.e(TAG, "Error in setPinned", e)
        }
    }

    suspend fun getAllNotesList(): List<NoteEntity> = try {
        noteDao.getAllNotesList()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Log.e(TAG, "Error in getAllNotesList", e)
        emptyList()
    }

    /** Destructive cleanup callers must fail closed when the reference set cannot be read. */
    suspend fun getAllNotesListOrThrow(): List<NoteEntity> = noteDao.getAllNotesList()

    /** Callers must check the result; failed archive writes must never look successful. */
    suspend fun setArchived(id: Long, isArchived: Boolean): SaveResult {
        val key = ArchiveVaultSecurity.getActiveVaultSubKey()
        return try { setArchivedResult(id, isArchived, key) } finally { key?.fill(0) }
    }

    /** A one-use, already-authorized key allows the vault UI to remain locked. */
    internal suspend fun setArchivedResult(id: Long, isArchived: Boolean, vaultKey: ByteArray?,
        deposit: VaultArchiveDeposit.WriteCapability? = null): SaveResult {
        return try {
            val existing = noteDao.getNoteByIdSync(id)
                ?: return SaveResult.Conflict("This note was removed. Refresh your notes and try again.")
            if (existing.isArchived == isArchived) return SaveResult.Saved(id, existing.updatedAt)
            if (vaultKey == null && (context == null || ArchiveVaultSecurity.getVaultStatus(context) == ArchiveVaultSecurity.VaultStatus.ENABLED) &&
                !(isArchived && deposit != null && context != null))
                return SaveResult.Locked("Enter your vault PIN to move this note.")
            val moved = if (isArchived) {
                val target = existing.copy(isArchived = true, isPinned = false)
                if (vaultKey == null && deposit != null) VaultArchiveDeposit.encrypt(requireNotNull(context), target, deposit)
                else VaultPayloadEncryptor.encryptNotePayload(target, vaultKey, context)
            } else if (VaultPayloadEncryptor.isVaultEncrypted(existing)) {
                when (val decrypted = VaultPayloadEncryptor.tryDecryptNotePayload(existing, vaultKey)) {
                    is VaultPayloadEncryptor.DecryptionResult.Success -> decrypted.note.copy(isArchived = false, isPinned = false)
                    else -> return SaveResult.Corrupt("This note could not be decrypted. Its saved data was kept.")
                }
            } else existing.copy(isArchived = false, isPinned = false)
            val saved = noteDao.compareAndSave(moved, existing.updatedAt, vaultKey)
                ?: return SaveResult.Conflict("This note changed while moving it. Refresh and try again.")
            SaveResult.Saved(saved.id, saved.updatedAt)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Archive write failed; saved note retained", error)
            SaveResult.Failure("Could not move the note. Check phone storage and try again.", error)
        }
    }

    suspend fun moveToTrash(id: Long) {
        try {
            noteDao.updateTrashStatus(id, true)
        } catch (e: Exception) {
            Log.e(TAG, "Error in moveToTrash", e)
        }
    }

    suspend fun restoreFromTrash(id: Long) {
        try {
            noteDao.updateTrashStatus(id, false)
        } catch (e: Exception) {
            Log.e(TAG, "Error in restoreFromTrash", e)
        }
    }

    suspend fun setColor(id: Long, colorKey: String) {
        try {
            noteDao.updateColor(id, colorKey)
        } catch (e: Exception) {
            Log.e(TAG, "Error in setColor", e)
        }
    }

    suspend fun setFont(id: Long, fontKey: String) {
        try {
            noteDao.updateFont(id, fontKey)
        } catch (e: Exception) {
            Log.e(TAG, "Error in setFont", e)
        }
    }

    suspend fun getTrashedNotesSync(): List<NoteEntity> = try {
        noteDao.getTrashedNotesSync().map { note ->
            if (VaultPayloadEncryptor.isVaultEncrypted(note)) {
                VaultPayloadEncryptor.decryptNotePayload(note)
            } else {
                note
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Error in getTrashedNotesSync", e)
        emptyList()
    }

    suspend fun emptyTrash(context: android.content.Context? = null) {
        val ctx = checkNotNull(context ?: this.context) { "emptyTrash requires a valid Context for pre-op safety snapshot." }
        val key = ArchiveVaultSecurity.getActiveVaultSubKey()
        try {
            com.focusbyrj.app.util.backup.MaintenanceGate.shared {
                val reviewed = noteDao.getTrashedNotesSync()
                if (reviewed.isEmpty()) return@shared
                checkNotNull(DataSafetyManager.writePreOpSnapshot(ctx, noteDao, "emptyTrash")) {
                    "Pre-operation snapshot failed. Trash was retained."
                }
                noteDao.deleteReviewedTrash(reviewed, key)
            }
        } finally {
            key?.fill(0)
        }
    }

    suspend fun renameLabel(oldLabel: String, newLabel: String) = changeLabel(oldLabel, newLabel.trim())

    suspend fun deleteLabel(label: String) = changeLabel(label, null)

    internal suspend fun changeLabel(
        oldLabel: String,
        newLabel: String?,
        persistSettings: () -> Unit = {}
    ): Map<Long, Pair<Long, Long>> {
        val subKey = ArchiveVaultSecurity.getActiveVaultSubKey()
        try {
            return noteDao.updateLabels(transform = { rawNote ->
                val note = when (val result = VaultPayloadEncryptor.tryDecryptNotePayload(rawNote, subKey)) {
                    is VaultPayloadEncryptor.DecryptionResult.Success -> result.note
                    is VaultPayloadEncryptor.DecryptionResult.NotEncrypted -> result.note
                    VaultPayloadEncryptor.DecryptionResult.VaultLocked -> error("Unlock the archive before changing labels across notes.")
                    else -> error("A private note could not be read. No labels were changed.")
                }
                val labels = note.getLabels()
                val updated = changeNoteLabels(labels, oldLabel, newLabel)
                if (updated == labels) null else {
                    val plain = note.copy(labelsJson = org.json.JSONArray(updated).toString(), updatedAt = System.currentTimeMillis())
                    if (VaultPayloadEncryptor.isVaultEncrypted(rawNote)) {
                        VaultPayloadEncryptor.encryptNotePayload(plain, subKey).also {
                            check(VaultPayloadEncryptor.isVaultEncrypted(it)) { "Could not protect the updated private note." }
                        }
                    } else plain
                }
            }, persistSettings = persistSettings)
        } finally {
            subKey?.fill(0)
        }
    }
}

internal fun changeNoteLabels(labels: List<String>, oldLabel: String, newLabel: String?): List<String> {
    if (labels.none { it.equals(oldLabel, ignoreCase = true) }) return labels
    return labels.mapNotNull { if (it.equals(oldLabel, ignoreCase = true)) newLabel else it }
        .distinctBy { it.lowercase(java.util.Locale.ROOT) }
}
