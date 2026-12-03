/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.data.note

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 0 AND isArchived = 0 ORDER BY isPinned DESC, COALESCE(sortPosition, updatedAt) DESC, id DESC")
    fun getAllActiveNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 0 AND isArchived = 1 ORDER BY COALESCE(sortPosition, updatedAt) DESC, id DESC")
    fun getArchivedNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 1 ORDER BY COALESCE(sortPosition, updatedAt) DESC, id DESC")
    fun getTrashedNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM keep_notes WHERE id = :id")
    fun getNoteById(id: Long): Flow<NoteEntity?>

    @Query("SELECT * FROM keep_notes WHERE id = :id")
    suspend fun getNoteByIdSync(id: Long): NoteEntity?

    @Query("SELECT * FROM keep_notes WHERE isArchived = 1")
    suspend fun getArchivedNotesSync(): List<NoteEntity>

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 0 AND isArchived = 0 ORDER BY isPinned DESC, COALESCE(sortPosition, updatedAt) DESC, id DESC")
    suspend fun getAllActiveNotesSync(): List<NoteEntity>

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 0 AND isArchived = 0 AND isChecklist = 1 ORDER BY isPinned DESC, COALESCE(sortPosition, updatedAt) DESC, id DESC")
    suspend fun getChecklistNotesSync(): List<NoteEntity>

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 0 AND isArchived = 0 AND isChecklist = 0 ORDER BY isPinned DESC, COALESCE(sortPosition, updatedAt) DESC, id DESC")
    suspend fun getTextNotesSync(): List<NoteEntity>

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 0 AND isArchived = 0 AND isPinned = 1 ORDER BY COALESCE(sortPosition, updatedAt) DESC, id DESC")
    suspend fun getPinnedNotesSync(): List<NoteEntity>

    @Query("""
        SELECT * FROM keep_notes 
        WHERE isTrashed = 0 AND isArchived = 0 
        AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR checklistJson LIKE '%' || :query || '%' OR labelsJson LIKE '%' || :query || '%')
        ORDER BY isPinned DESC, COALESCE(sortPosition, updatedAt) DESC, id DESC
    """)
    fun searchNotes(query: String): Flow<List<NoteEntity>>

    @Query("""
        SELECT * FROM keep_notes 
        WHERE isTrashed = 0 AND isArchived = 0 
        AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR checklistJson LIKE '%' || :query || '%' OR labelsJson LIKE '%' || :query || '%')
        ORDER BY isPinned DESC, COALESCE(sortPosition, updatedAt) DESC, id DESC
    """)
    suspend fun searchNotesSync(query: String): List<NoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNoteStored(note: NoteEntity): Long

    suspend fun insertNote(note: NoteEntity): Long {
        MediaRetirement.protect(note)
        if (note.id != 0L) MediaRetirement.beforeChange(getNoteByIdSync(note.id), note)
        return insertNoteStored(note)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotesStored(notes: List<NoteEntity>)

    suspend fun insertNotes(notes: List<NoteEntity>) {
        notes.forEach { MediaRetirement.protect(it) }
        notes.filter { it.id != 0L }.forEach { MediaRetirement.beforeChange(getNoteByIdSync(it.id), it) }
        insertNotesStored(notes)
    }

    @androidx.room.Transaction
    suspend fun withMediaReferenceSnapshot(consume: suspend (List<NoteEntity>) -> Unit) {
        consume(getAllNotesList())
    }

    /** Rollback must never expose a committed empty table if reinsertion fails. */
    @androidx.room.Transaction
    suspend fun replaceAllNotes(notes: List<NoteEntity>) {
        deleteAllNotes()
        insertNotes(notes)
    }

    @Update
    suspend fun updateNoteStored(note: NoteEntity): Int

    suspend fun updateNoteUnchecked(note: NoteEntity): Int {
        MediaRetirement.beforeChange(getNoteByIdSync(note.id), note)
        return updateNoteStored(note)
    }

    @androidx.room.Transaction
    suspend fun updateNote(note: NoteEntity): Int {
        val current = getNoteByIdSync(note.id) ?: return 0
        return updateNoteUnchecked(note.copy(updatedAt = maxOf(note.updatedAt, current.updatedAt + 1)))
    }

    @androidx.room.Transaction
    suspend fun compareAndSave(note: NoteEntity, expected: Long, vaultKey: ByteArray? = null): NoteEntity? {
        val current = getNoteByIdSync(note.id) ?: return null
        if (current.updatedAt != expected) return null
        val saved = note.copy(
            trashedAt = if (note.isTrashed) note.trashedAt ?: current.trashedAt ?: System.currentTimeMillis() else null,
            sortPosition = current.sortPosition,
            updatedAt = maxOf(note.updatedAt, expected + 1)
        )
        MediaRetirement.beforeChange(current, saved, vaultKey)
        return if (updateNoteStored(saved) == 1) saved else null
    }

    @androidx.room.Transaction
    suspend fun updateLabels(
        transform: (NoteEntity) -> NoteEntity?,
        persistSettings: () -> Unit
    ): Map<Long, Pair<Long, Long>> {
        val revisions = mutableMapOf<Long, Pair<Long, Long>>()
        for (current in getAllNotesList()) {
            val updated = transform(current) ?: continue
            val saved = checkNotNull(compareAndSave(updated, current.updatedAt)) { "A note changed during label editing." }
            revisions[current.id] = current.updatedAt to saved.updatedAt
        }
        persistSettings()
        return revisions
    }

    @androidx.room.Transaction
    suspend fun editChecklistItem(id: Long, itemId: String, remove: Boolean): NoteEntity? {
        val current = getNoteByIdSync(id) ?: return null
        if (current.isArchived || current.isTrashed || !current.isChecklist ||
            com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(current)) return null
        val existing = current.getChecklistItems()
        if (existing.none { it.id == itemId }) return null
        val items = existing.mapNotNull { item ->
            if (item.id != itemId) item else if (remove) null else item.copy(isChecked = !item.isChecked)
        }
        val (pending, done) = items.partition { !it.isChecked }
        val saved = current.copy(checklistJson = ChecklistItem.listToJson(pending + done),
            updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1))
        updateNoteUnchecked(saved)
        return saved
    }

    /**
     * Hard-deletes a note row. Only call this from emptyTrash, backup restore
     * transactional cleanup, or media-cleanup paths. All UI delete flows should
     * use [softDeleteNote] or [updateTrashStatus] instead.
     */
    @Query("DELETE FROM keep_notes WHERE id = :id AND isTrashed = 1 AND updatedAt = :revision AND trashedAt IS :trashedAt AND createdAt = :createdAt")
    suspend fun deleteReviewedRow(id: Long, revision: Long, trashedAt: Long?, createdAt: Long): Int

    @androidx.room.Transaction
    suspend fun deleteReviewed(id: Long, revision: Long, trashedAt: Long?, createdAt: Long, vaultKey: ByteArray? = null): Int {
        val stored = getNoteByIdSync(id) ?: return 0
        val deleted = deleteReviewedRow(id, revision, trashedAt, createdAt)
        if (deleted == 1) MediaRetirement.beforeChange(stored, null, vaultKey)
        return deleted
    }

    @androidx.room.Transaction
    suspend fun deleteReviewedTrash(notes: List<NoteEntity>, vaultKey: ByteArray?) {
        for (note in notes) {
            deleteReviewed(note.id, note.updatedAt, note.trashedAt, note.createdAt, vaultKey)
        }
    }

    @Delete
    suspend fun deleteNoteStored(note: NoteEntity)

    @androidx.room.Transaction
    suspend fun deleteNote(note: NoteEntity) {
        MediaRetirement.beforeChange(getNoteByIdSync(note.id), null)
        deleteNoteStored(note)
    }

    /**
     * Soft-delete: moves note to trash with a [trashedAt] timestamp.
     * This is the safe primary delete path for all UI-triggered deletions.
     * Permanently deleted only after 30 days via [purgeExpiredNote].
     */
    @Query("UPDATE keep_notes SET isTrashed = 1, isPinned = 0, trashedAt = :now, updatedAt = MAX(updatedAt + 1, :now) WHERE id = :id")
    suspend fun softDeleteNote(id: Long, now: Long = System.currentTimeMillis())

    /**
     * Hard-deletes exactly the notes whose IDs are in [ids].
     * Safe to call because the caller controls the exact set.
     * Used by explicit empty-trash operations.
     */
    @Query("DELETE FROM keep_notes WHERE id IN (:ids)")
    suspend fun hardDeleteNotesByIds(ids: List<Long>)

    @Query("SELECT id FROM keep_notes")
    suspend fun getNoteIds(): List<Long>

    /**
     * Returns trashed notes older than [cutoffMs] for 30-day auto-purge.
     * @param cutoffMs epoch ms before which notes are considered expired.
     */
    @Query("SELECT * FROM keep_notes WHERE isTrashed = 1 AND trashedAt IS NOT NULL AND trashedAt < :cutoffMs")
    suspend fun getExpiredTrashedNotes(cutoffMs: Long): List<NoteEntity>

    @Query("""
        DELETE FROM keep_notes
        WHERE id = :id AND isTrashed = 1 AND trashedAt = :trashedAt
            AND trashedAt < :cutoffMs AND updatedAt = :updatedAt
    """)
    suspend fun purgeExpiredNote(id: Long, trashedAt: Long?, updatedAt: Long, cutoffMs: Long): Int

    @Query("UPDATE keep_notes SET sortPosition = :updatedAt WHERE id = :id")
    suspend fun updateNoteOrder(id: Long, updatedAt: Long)

    @Query("UPDATE keep_notes SET isPinned = :isPinned, updatedAt = MAX(updatedAt + 1, :updatedAt) WHERE id = :id")
    suspend fun updatePinStatus(id: Long, isPinned: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE keep_notes SET isArchived = :isArchived, isPinned = 0, updatedAt = MAX(updatedAt + 1, :updatedAt) WHERE id = :id")
    suspend fun updateArchiveStatus(id: Long, isArchived: Boolean, updatedAt: Long = System.currentTimeMillis())

    /**
     * Updates trash status and records [trashedAt] when moving to trash,
     * or clears [trashedAt] when restoring from trash.
     */
    @Query("UPDATE keep_notes SET isTrashed = :isTrashed, isPinned = 0, updatedAt = MAX(updatedAt + 1, :updatedAt), trashedAt = CASE WHEN :isTrashed = 1 THEN :updatedAt ELSE NULL END WHERE id = :id")
    suspend fun updateTrashStatus(id: Long, isTrashed: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE keep_notes SET colorKey = :colorKey, updatedAt = MAX(updatedAt + 1, :updatedAt) WHERE id = :id")
    suspend fun updateColor(id: Long, colorKey: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE keep_notes SET fontKey = :fontKey, updatedAt = MAX(updatedAt + 1, :updatedAt) WHERE id = :id")
    suspend fun updateFont(id: Long, fontKey: String, updatedAt: Long = System.currentTimeMillis())

    @Query("SELECT * FROM keep_notes WHERE isTrashed = 1")
    suspend fun getTrashedNotesSync(): List<NoteEntity>

    @Query("DELETE FROM keep_notes WHERE isTrashed = 1")
    suspend fun emptyTrash()

    @Query("SELECT * FROM keep_notes")
    suspend fun getAllNotesList(): List<NoteEntity>

    @Query("DELETE FROM keep_notes")
    suspend fun deleteAllNotes()
}
