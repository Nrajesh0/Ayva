package com.focusbyrj.app.ui.screens.notes

import androidx.room.withTransaction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.data.note.*
import com.focusbyrj.app.util.crypto.VaultPayloadEncryptor
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34], application = FocusApplication::class)
class ArchiveMoveTest {
    private val app get() = ApplicationProvider.getApplicationContext<FocusApplication>()
    private val dao get() = NoteDatabase.getInstance(app).noteDao()
    private lateinit var model: NotesViewModel
    private lateinit var store: androidx.lifecycle.ViewModelStore
    @Before fun setup() = runBlocking {
        dao.deleteAllNotes()
        NotesViewModel.latestNotesCache.clear()
        ArchiveVaultSecurity.lockVault()
        app.getSharedPreferences(ArchiveVaultSecurity.PREFS_NAME, 0).edit().clear().commit()
        model = NotesViewModel(app)
        store = androidx.lifecycle.ViewModelStore().also { it.put("archive-test", model) }
    }
    @After fun cleanup() = runBlocking {
        model.cancelArchiveMoveAuthorization()
        store.clear()
        NotesViewModel.latestNotesCache.clear()
        for (name in listOf("pending_vault_draft.enc", "pending_vault_draft.vault"))
            for (suffix in listOf("", ".bak", ".new")) java.io.File(app.filesDir, name + suffix).delete()
        ArchiveVaultSecurity.lockVault()
        dao.deleteAllNotes()
        app.getSharedPreferences(ArchiveVaultSecurity.PREFS_NAME, 0).edit().clear().commit()
        Unit
    }
    private fun awaitFinished() {
        val deadline = System.nanoTime() + 30_000_000_000L
        while (model.archiveMove.value.phase == NotesViewModel.ArchiveMovePhase.SAVING && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10)
        }
        assertNotEquals("Archive move timed out", NotesViewModel.ArchiveMovePhase.SAVING, model.archiveMove.value.phase)
    }
    private fun enableLockedVault() {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456")); ArchiveVaultSecurity.lockVault()
    }
    private fun authorize() {
        assertTrue(model.verifyArchiveMovePin("123456") is ArchiveVaultSecurity.VerifyResult.Success)
        model.continueArchiveMove()
        assertTrue(ArchiveVaultSecurity.isVaultLocked(app))
        awaitFinished()
    }

    @Test fun closingANormalDraftStoresItOnceBeforeClosingTheEditor() = runBlocking {
        model.openNewNote()
        model.updateEditorTitle("A normal saved note")
        model.closeEditor()
        val deadline = System.nanoTime() + 10_000_000_000L
        while (model.editingState.value != null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull("Save status: ${model.saveStatus.value}", model.editingState.value)
        val stored = dao.getAllNotesList().single { it.title == "A normal saved note" }
        assertTrue(stored.id > 0)
        assertEquals(NotesViewModel.NoteSaveStatus.Saved(stored.id), model.saveStatus.value)
    }

    @Test fun delayedDockResultsCannotReplaceAnotherOpenDraft() {
        model.openNewNote()
        model.updateEditorTitle("Keep the active draft")
        val before = model.editingState.value!!
        model.openNewNoteWithVoice("Delayed speech result")
        assertEquals(before, model.editingState.value)
        model.openNewNoteWithImages(listOf(android.net.Uri.parse("content://fixture/delayed-image")))
        assertEquals(before, model.editingState.value)
        val drawing = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            model.openNewNoteWithDrawing(drawing)
            assertEquals(before, model.editingState.value)
        } finally { drawing.recycle() }
    }

    @Test fun lockedCardMoveAsksInlineAndEncryptsOnlyAfterCorrectPin() = runBlocking {
        val note = NoteEntity(id = 81001, title = "Private title", content = "Private content", isPinned = true)
        dao.insertNote(note); enableLockedVault()
        model.archiveNote(note)
        assertEquals(NotesViewModel.ArchiveMovePhase.UNLOCK, model.archiveMove.value.phase)
        assertEquals(note, dao.getNoteByIdSync(note.id))
        assertTrue(model.verifyArchiveMovePin("111111") is ArchiveVaultSecurity.VerifyResult.Incorrect)
        assertEquals(note, dao.getNoteByIdSync(note.id))
        authorize()
        assertEquals(NotesViewModel.ArchiveMovePhase.SUCCESS, model.archiveMove.value.phase)
        val stored = dao.getNoteByIdSync(note.id)!!
        assertTrue(stored.isArchived); assertFalse(stored.isPinned)
        assertTrue(VaultPayloadEncryptor.isVaultEncrypted(stored))
        assertNotEquals(note.content, stored.content)
        assertEquals(NoteFolder.NOTES, model.currentFolder.value)
        assertTrue(ArchiveVaultSecurity.verifyPasscode(app, "123456") is ArchiveVaultSecurity.VerifyResult.Success)
        val result = VaultPayloadEncryptor.tryDecryptNotePayload(stored) as VaultPayloadEncryptor.DecryptionResult.Success
        assertEquals(note.title, result.note.title); assertEquals(note.content, result.note.content)
    }

    @Test fun cancellingAuthorizationKeepsSelectionAndOriginalData() = runBlocking {
        val note = NoteEntity(id = 81002, title = "Keep me")
        dao.insertNote(note); enableLockedVault(); model.selectNote(note.id)
        model.archiveSelectedNotes()
        assertTrue(model.verifyArchiveMovePin("123456") is ArchiveVaultSecurity.VerifyResult.Success)
        model.cancelArchiveMoveAuthorization()
        model.continueArchiveMove() // A stale sheet callback cannot use the cancelled authorization.
        assertEquals(note, dao.getNoteByIdSync(note.id))
        assertEquals(setOf(note.id), model.selectedNoteIds.value)
        assertTrue(ArchiveVaultSecurity.isVaultLocked(app))
    }

    @Test fun newEditorNoteArchivesLatestDraftOnceBeforeAutosaveDebounce() = runBlocking {
        val mutex = persistenceMutex()
        mutex.lock()
        try {
            model.openNewNote()
            model.updateEditorTitle("Brand new")
            model.updateEditorContent("Latest unsaved content")
            model.archiveCurrentNote()
            assertEquals(NotesViewModel.ArchiveMovePhase.SAVING, model.archiveMove.value.phase)
            assertEquals("Latest unsaved content", model.editingState.value?.content)
        } finally {
            mutex.unlock()
        }
        awaitFinished()
        assertEquals(model.archiveMove.value.message, NotesViewModel.ArchiveMovePhase.SUCCESS, model.archiveMove.value.phase)
        assertNull(model.editingState.value)
        val rows = dao.getAllNotesList()
        assertEquals(1, rows.size)
        assertTrue(rows.single().isArchived)
        assertEquals("Brand new", rows.single().title)
        assertEquals("Latest unsaved content", rows.single().content)
        model.archiveCurrentNote()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, dao.getAllNotesList().size)
    }

    @Test fun protectedEditorMoveKeepsDraftUntilAuthorizationAndSaveComplete() = runBlocking {
        val original = NoteEntity(id = 81003, title = "Original", content = "Before")
        dao.insertNote(original); enableLockedVault()
        model.openExistingNote(original); model.updateEditorContent("Newest private draft")
        model.archiveCurrentNote()
        assertNotNull(model.editingState.value)
        assertEquals(NotesViewModel.ArchiveMovePhase.UNLOCK, model.archiveMove.value.phase)
        model.updateEditorContent("Newest draft received during PIN entry")
        authorize()
        assertEquals(NotesViewModel.ArchiveMovePhase.SUCCESS, model.archiveMove.value.phase)
        assertNull(model.editingState.value)
        assertTrue(ArchiveVaultSecurity.verifyPasscode(app, "123456") is ArchiveVaultSecurity.VerifyResult.Success)
        val stored = dao.getNoteByIdSync(original.id)!!
        val plain = (VaultPayloadEncryptor.tryDecryptNotePayload(stored) as VaultPayloadEncryptor.DecryptionResult.Success).note
        assertEquals("Newest draft received during PIN entry", plain.content)
        assertEquals(1, dao.getAllNotesList().size)
    }

    @Test fun editorConflictKeepsLatestLocalDraftAndDoesNotOverwriteOtherWriter() = runBlocking {
        val original = NoteEntity(id = 81004, title = "Original", content = "Before")
        dao.insertNote(original); model.openExistingNote(original)
        model.updateEditorContent("Keep this unsaved draft")
        dao.updateNote(original.copy(content = "Changed elsewhere"))
        model.archiveCurrentNote(); awaitFinished()
        assertEquals(NotesViewModel.ArchiveMovePhase.ERROR, model.archiveMove.value.phase)
        assertEquals("Keep this unsaved draft", model.editingState.value!!.content)
        assertEquals("Changed elsewhere", dao.getNoteByIdSync(original.id)!!.content)
        assertFalse(dao.getNoteByIdSync(original.id)!!.isArchived)
        assertFalse(model.archiveMove.value.editorClosed)
    }

    @Test fun selectedBatchRollsBackIfAnyTargetIsMissing() = runBlocking {
        val note = NoteEntity(id = 81005, title = "Keep original", isPinned = true)
        dao.insertNote(note)
        model.selectNote(note.id); model.selectNote(99999)
        model.archiveSelectedNotes(); awaitFinished()
        assertEquals(NotesViewModel.ArchiveMovePhase.ERROR, model.archiveMove.value.phase)
        assertEquals(note, dao.getNoteByIdSync(note.id))
        assertEquals(setOf(note.id, 99999L), model.selectedNoteIds.value)
    }

    @Test fun restoreInvalidatesPendingMoveWithoutChangingNotesOrDiscardingDraft() = runBlocking {
        val note = NoteEntity(id = 81006, title = "Existing")
        dao.insertNote(note); enableLockedVault()
        model.openExistingNote(note); model.updateEditorContent("Retained draft")
        model.archiveCurrentNote(); NotesStorageVersion.replaced()
        authorize()
        assertEquals(NotesViewModel.ArchiveMovePhase.ERROR, model.archiveMove.value.phase)
        assertFalse(dao.getNoteByIdSync(note.id)!!.isArchived)
        assertEquals("Retained draft", model.editingState.value!!.content)
        assertTrue(ArchiveVaultSecurity.isVaultLocked(app))
    }

    @Test fun unarchiveEditorSavesRecentEditsToSameNoteAndRelocksVault() = runBlocking {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val private = NoteEntity(id = 81007, title = "Private", content = "Old", isArchived = true)
        val encrypted = VaultPayloadEncryptor.encryptNotePayload(private, context = app)
        dao.insertNote(encrypted); model.openExistingNote(encrypted)
        model.updateEditorContent("Latest public content")
        model.unarchiveCurrentNote(); awaitFinished()
        assertEquals(NotesViewModel.ArchiveMovePhase.SUCCESS, model.archiveMove.value.phase)
        assertNull(model.editingState.value)
        val stored = dao.getNoteByIdSync(private.id)!!
        assertFalse(stored.isArchived)
        assertEquals("Latest public content", stored.content)
        assertEquals(1, dao.getAllNotesList().size)
        assertTrue(ArchiveVaultSecurity.isVaultLocked(app))
    }

    @Test fun repositoryReportsLockedAndCorruptFailuresWithoutChangingCiphertext() = runBlocking {
        val repo = NoteRepository(dao, app)
        val note = NoteEntity(id = 81008, title = "Keep data")
        dao.insertNote(note); enableLockedVault()
        assertTrue(repo.setArchived(note.id, true) is NoteRepository.SaveResult.Locked)
        assertEquals(note, dao.getNoteByIdSync(note.id))
        val corrupt = note.copy(isArchived = true, content = "ENC_VAULT_V1:broken")
        dao.updateNote(corrupt)
        val original = dao.getNoteByIdSync(note.id)!!
        assertTrue(ArchiveVaultSecurity.verifyPasscode(app, "123456") is ArchiveVaultSecurity.VerifyResult.Success)
        assertTrue(repo.setArchived(note.id, false) is NoteRepository.SaveResult.Corrupt)
        assertEquals(original, dao.getNoteByIdSync(note.id))
    }

    @Test fun unsupportedCredentialFormatReportsErrorAndNeverResetsVault() = runBlocking {
        val note = NoteEntity(id = 81009, title = "Keep original")
        dao.insertNote(note); enableLockedVault()
        val prefs = app.getSharedPreferences(ArchiveVaultSecurity.PREFS_NAME, 0)
        prefs.edit().putString("kdf_type", "argon2id").commit()
        val originalPrefs = prefs.all
        model.archiveNote(note)
        assertTrue(model.verifyArchiveMovePin("123456") is ArchiveVaultSecurity.VerifyResult.Error)
        assertEquals(NotesViewModel.ArchiveMovePhase.UNLOCK, model.archiveMove.value.phase)
        assertEquals(note, dao.getNoteByIdSync(note.id))
        assertEquals(originalPrefs, prefs.all)
    }
    @Test fun anEarlierRecoveryDraftCannotBeOverwrittenByANewMove() = runBlocking {
        val note = NoteEntity(id = 81010, title = "Keep note")
        dao.insertNote(note)
        val recovery = java.io.File(app.filesDir, "pending_vault_draft.enc")
        val bytes = "Synthetic earlier encrypted recovery file".toByteArray()
        recovery.writeBytes(bytes)
        model.archiveNote(note)
        assertEquals(NotesViewModel.ArchiveMovePhase.ERROR, model.archiveMove.value.phase)
        assertEquals(note, dao.getNoteByIdSync(note.id))
        assertArrayEquals(bytes, recovery.readBytes())
    }

    @Test fun canceledPinVerificationCannotRepublishTheVaultKey() = runBlocking {
        enableLockedVault()
        val attempt = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            ArchiveVaultSecurity.verifyPasscodeAsync(app, "123456")
        }
        ArchiveVaultSecurity.lockForBackground()
        attempt.cancel()
        attempt.join()
        assertNull(ArchiveVaultSecurity.getActiveVaultSubKey())
        assertFalse(ArchiveVaultSecurity.keyAvailable.value)
        assertTrue(ArchiveVaultSecurity.verifyPasscodeAsync(app, "123456") is ArchiveVaultSecurity.VerifyResult.Success)
        assertTrue(ArchiveVaultSecurity.keyAvailable.value)
    }

    @Test fun aStalePlaintextPrivateCardCannotOpenAfterRelocking() = runBlocking {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val plain = NoteEntity(id = 81011, title = "Private cached title", isArchived = true)
        val encrypted = VaultPayloadEncryptor.encryptNotePayload(plain, context = app)
        dao.insertNote(encrypted)
        NotesViewModel.latestNotesCache[plain.id] = plain
        ArchiveVaultSecurity.lockVault()
        model.openExistingNote(plain)
        assertNull(model.editingState.value)
        // A stale Active card supplies only the ID. Persisted vault state decides what to open.
        model.openNoteById(plain.id)
        val deadline = System.nanoTime() + 10_000_000_000
        while (model.currentFolder.value != NoteFolder.ARCHIVE && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(NoteFolder.ARCHIVE, model.currentFolder.value)
        assertNull(model.editingState.value)
    }

    @Test fun repositoryWithNoSecurityContextCannotWriteUnprotectedArchive() = runBlocking {
        val note = NoteEntity(id = 81012, title = "Keep protection")
        dao.insertNote(note)
        assertTrue(NoteRepository(dao).setArchived(note.id, true) is NoteRepository.SaveResult.Locked)
        assertEquals(note, dao.getNoteByIdSync(note.id))
    }

    private fun persistenceMutex(): kotlinx.coroutines.sync.Mutex = model.javaClass.getDeclaredField("persistMutex").run {
        isAccessible = true; get(model) as kotlinx.coroutines.sync.Mutex
    }

    @Test fun undoDuringFirstInsertKeepsTheSameDurableNote() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val databaseWriter = async(Dispatchers.IO) {
            NoteDatabase.getInstance(app).withTransaction {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()
        try {
            model.openNewNote()
            model.updateEditorContent("Original draft")
            model.pushUndoSnapshot()
            model.updateEditorContent("Revised draft")
            val mutex = persistenceMutex()
            val deadline = System.nanoTime() + 10_000_000_000
            while (!mutex.isLocked && System.nanoTime() < deadline) Thread.sleep(10)
            assertTrue("First save must already be in progress", mutex.isLocked)
            model.undo()
            assertEquals("Original draft", model.editingState.value?.content)
        } finally { release.complete(Unit) }
        databaseWriter.await()
        model.closeEditor()
        val deadline = System.nanoTime() + 10_000_000_000
        while (model.editingState.value != null && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull(model.editingState.value)
        assertEquals("Original draft", dao.getAllNotesList().single().content)
    }

    @Test fun bothThePersistedAndMemoryDraftSurviveRecovery() = runBlocking {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val key = ArchiveVaultSecurity.getActiveVaultSubKey()!!
        val diskNote = VaultPayloadEncryptor.encryptNotePayload(
            NoteEntity(title = "First recovery draft", content = "Kept on disk", isArchived = true), key
        )
        val diskFile = java.io.File(app.filesDir, "pending_vault_draft.enc")
        val bytes = org.json.JSONObject().put("content", diskNote.content).put("title", diskNote.title)
            .put("updatedAt", diskNote.updatedAt).put("createdAt", diskNote.createdAt).toString().toByteArray()
        com.focusbyrj.app.util.crypto.EncryptedMediaStorage.writeEncryptedBytes(diskFile, bytes)
        bytes.fill(0)
        val original = NoteEntity(title = "Second note", content = "Saved version", isArchived = true)
        val id = dao.insertNote(VaultPayloadEncryptor.encryptNotePayload(original, key))
        try {
            model.openExistingNote(dao.getNoteByIdSync(id)!!)
            model.updateEditorContent("Kept in memory")
            model.lockVault()
            assertTrue(diskFile.exists())
            assertTrue(model.verifyVaultPasscodeAsync("123456") is ArchiveVaultSecurity.VerifyResult.Success)
            kotlinx.coroutines.withTimeout(10_000) {
                while (dao.getAllNotesList().size != 3 || diskFile.exists()) kotlinx.coroutines.delay(20)
            }
            val bodies = dao.getAllNotesList().map {
                (VaultPayloadEncryptor.tryDecryptNotePayload(it, key) as VaultPayloadEncryptor.DecryptionResult.Success).note.content
            }
            assertEquals(setOf("Kept on disk", "Kept in memory", "Saved version"), bodies.toSet())
        } finally { key.fill(0) }
    }

    @Test fun interruptedPinRemovalRecoversTheProtectedSnapshotAndNote() = runBlocking {
        val id = dao.insertNote(NoteEntity(title = "Protected", isArchived = true))
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val path = requireNotNull(com.focusbyrj.app.util.backup.DataSafetyManager.writePreOpSnapshot(app, dao, "pin_change_test"))
        val file = java.io.File(path)
        val original = file.readBytes()
        val journal = com.focusbyrj.app.util.backup.RestoreJournal
        journal.checkpointHook = { if (it == "before_commit") error("Interrupted PIN removal") }
        try {
            assertFalse(ArchiveVaultSecurity.disablePasscode(app))
        } finally { journal.checkpointHook = null }
        assertArrayEquals(original, file.readBytes())
        assertTrue(ArchiveVaultSecurity.isVaultLocked(app))
        assertTrue(VaultPayloadEncryptor.isVaultEncrypted(dao.getNoteByIdSync(id)!!))
        assertTrue(ArchiveVaultSecurity.verifyPasscodeAsync(app, "123456") is ArchiveVaultSecurity.VerifyResult.Success)
        assertTrue(ArchiveVaultSecurity.disablePasscode(app))
        assertEquals("Protected", dao.getNoteByIdSync(id)?.title)
    }

    @Test fun screenDestructionDuringNewNoteMoveFinishesOneDurableSave() = runBlocking {
        model.openNewNote(); model.updateEditorContent("Keep after screen closes")
        val mutex = persistenceMutex(); mutex.lock()
        try { model.archiveCurrentNote(); store.clear() } finally { mutex.unlock() }
        awaitFinished()
        assertEquals(NotesViewModel.ArchiveMovePhase.SUCCESS, model.archiveMove.value.phase)
        val rows = dao.getAllNotesList()
        assertEquals(1, rows.size); assertTrue(rows.single().isArchived)
        assertEquals("Keep after screen closes", rows.single().content)
    }

    @Test fun screenDestructionDuringPrivateMoveSavesEncryptedRecoveryBeforeWipingKey() = runBlocking {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val original = VaultPayloadEncryptor.encryptNotePayload(NoteEntity(id = 81013,
            title = "Private", content = "Old body", isArchived = true), context = app)
        dao.insertNote(original); model.openExistingNote(original)
        model.updateEditorContent("Private unsaved draft after screen closes")
        val mutex = persistenceMutex(); mutex.lock()
        try { model.unarchiveCurrentNote(); store.clear() } finally { mutex.unlock() }
        awaitFinished()
        assertEquals(NotesViewModel.ArchiveMovePhase.ERROR, model.archiveMove.value.phase)
        assertEquals(original, dao.getNoteByIdSync(original.id))
        assertNull(model.editingState.value); assertTrue(ArchiveVaultSecurity.isVaultLocked(app))
        val recovery = java.io.File(app.filesDir, "pending_vault_draft.enc")
        assertTrue(recovery.isFile)
        assertFalse(recovery.readBytes().decodeToString().contains("Private unsaved draft"))
        val bytes = com.focusbyrj.app.util.crypto.EncryptedMediaStorage.readDecryptedBytes(recovery)!!
        try {
            val payload = org.json.JSONObject(bytes.decodeToString())
            assertTrue(payload.getString("content").startsWith("ENC_VAULT_V1:"))
            assertFalse(bytes.decodeToString().contains("Private unsaved draft"))
        } finally { bytes.fill(0) }
    }

    @Test fun lateEditorChangeBeforeWriteRejectsMoveAndKeepsNewerDraft() = runBlocking {
        model.openNewNote(); model.updateEditorContent("Initial snapshot")
        val mutex = persistenceMutex(); mutex.lock()
        try {
            model.archiveCurrentNote()
            model.updateEditorContent("A later change that must survive")
        } finally { mutex.unlock() }
        awaitFinished()
        assertEquals(NotesViewModel.ArchiveMovePhase.ERROR, model.archiveMove.value.phase)
        assertEquals("A later change that must survive", model.editingState.value!!.content)
        assertTrue(dao.getAllNotesList().none { it.isArchived })
    }

    @Test fun anInterruptedAtomicRecoveryWriteCanRecoverBeforeAnotherMove() = runBlocking {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val privateDraft = VaultPayloadEncryptor.encryptNotePayload(NoteEntity(title = "Recover earlier draft",
            content = "Earlier body", isArchived = true), context = app)
        val json = org.json.JSONObject().put("id", 0).put("title", privateDraft.title)
            .put("content", privateDraft.content).put("isArchived", true).put("createdAt", 1).put("updatedAt", 1)
        val file = java.io.File(app.filesDir, "pending_vault_draft.enc")
        com.focusbyrj.app.util.crypto.EncryptedMediaStorage.writeEncryptedBytes(file, json.toString().toByteArray())
        val backup = java.io.File(file.path + ".bak")
        assertTrue(file.renameTo(backup)); ArchiveVaultSecurity.lockVault()
        assertTrue(model.verifyVaultPasscode("123456") is ArchiveVaultSecurity.VerifyResult.Success)
        val deadline = System.nanoTime() + 30_000_000_000L
        while ((backup.exists() || file.exists() || dao.getAllNotesList().isEmpty()) && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10)
        }
        assertFalse(backup.exists()); assertFalse(file.exists())
        val rows = dao.getAllNotesList()
        assertEquals(1, rows.size)
        val recovered = VaultPayloadEncryptor.tryDecryptNotePayload(rows.single()) as VaultPayloadEncryptor.DecryptionResult.Success
        assertEquals("Recover earlier draft", recovered.note.title)
    }

    @Test fun authenticatedRecoveryUpdatesUnchangedOriginalRevision() = runBlocking {
        assertTrue(ArchiveVaultSecurity.setPasscode(app, "123456"))
        val original = NoteEntity(id = 81050, title = "Private", content = "Previous", isArchived = true)
        dao.insertNote(VaultPayloadEncryptor.encryptNotePayload(original, context = app))
        val modified = VaultPayloadEncryptor.encryptNotePayload(original.copy(content = "Recovered edit"), context = app)
        val data = org.json.JSONObject().put("id", original.id).put("title", modified.title)
            .put("content", modified.content).put("isArchived", true).put("createdAt", original.createdAt)
            .put("updatedAt", modified.updatedAt).put("baseRevision", original.updatedAt)
            .put("lineage", com.focusbyrj.app.util.backup.DataSafetyManager.noteLineage(app))
        val file = java.io.File(app.filesDir, "pending_vault_draft.enc")
        com.focusbyrj.app.util.crypto.EncryptedMediaStorage.writeEncryptedBytes(file, data.toString().toByteArray())
        ArchiveVaultSecurity.lockVault()
        assertTrue(model.verifyVaultPasscode("123456") is ArchiveVaultSecurity.VerifyResult.Success)

        val deadline = System.nanoTime() + 30_000_000_000L
        while (file.exists() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertFalse(file.exists())
        val stored = dao.getAllNotesList().single()
        assertEquals(original.id, stored.id)
        assertEquals("Recovered edit", VaultPayloadEncryptor.decryptNotePayload(stored).content)
    }

    @Test fun openingAnotherNoteCannotDiscardTheCurrentDraft() {
        val target = NoteEntity(id = 74101, title = "Target note", content = "Saved content")
        runBlocking { dao.insertNote(target) }
        model.openNewNote()
        model.updateEditorTitle("Unfinished draft")
        val session = model.editingState.value!!.sessionId
        model.openNoteById(target.id)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(session, model.editingState.value!!.sessionId)
        assertEquals("Unfinished draft", model.editingState.value!!.title)
    }
    @Test fun aDeletedNoteCannotBeOpenedFromAStalePresentationCache() {
        org.robolectric.shadows.ShadowToast.reset()
        val deleted = NoteEntity(id = 74102, title = "Removed note", content = "Do not resurrect")
        NotesViewModel.latestNotesCache[deleted.id] = deleted
        model.openNoteById(deleted.id)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline && org.robolectric.shadows.ShadowToast.getTextOfLatestToast() != "This note is no longer available.") {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertNull(model.editingState.value)
        assertEquals("This note is no longer available.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

}
