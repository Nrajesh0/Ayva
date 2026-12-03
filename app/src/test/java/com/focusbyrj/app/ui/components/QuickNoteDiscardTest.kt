package com.focusbyrj.app.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.FocusApplication
import com.focusbyrj.app.data.note.ChecklistItem
import com.focusbyrj.app.data.note.NoteDatabase
import com.focusbyrj.app.data.note.NoteEntity
import com.focusbyrj.app.widget.QuickEditNoteOverlay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = FocusApplication::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickNoteDiscardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<FocusApplication>()
    private val dao get() = NoteDatabase.getInstance(app).noteDao()

    @Test fun discardAfterChecklistEditAndPauseKeepsTheStoredNote() {
        val original = runBlocking {
            val note = NoteEntity(
                title = "Original title",
                isChecklist = true,
                checklistJson = ChecklistItem.listToJson(listOf(ChecklistItem(text = "Original item")))
            )
            dao.getNoteByIdSync(dao.insertNote(note))!!
        }
        var open by mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (open) QuickEditNoteOverlay(
                    noteId = original.id,
                    createNew = false,
                    autoVoice = false,
                    initialIsChecklist = true,
                    onDismiss = { open = false },
                    onSaved = { error("Discard must not save the note") }
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(original.title).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(original.title).performTextReplacement("Unsaved title")
        compose.onNodeWithContentDescription("Incomplete").performClick()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("Unsaved title").assertExists()
        val storedDraft = EditorDraftStore(app, "quick-note:${original.id}")
        assertEquals("Unsaved title", storedDraft.read().optString("title"))
        assertEquals(original, runBlocking { dao.getNoteByIdSync(original.id) })

        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertFalse(open) }
        assertEquals(original, runBlocking { dao.getNoteByIdSync(original.id) })
        assertFalse(storedDraft.read().has("title"))
    }
}
