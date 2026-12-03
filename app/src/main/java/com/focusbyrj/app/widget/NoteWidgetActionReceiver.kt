/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.focusbyrj.app.data.note.NoteDatabase
import com.focusbyrj.app.ui.screens.notes.NotesViewModel
import com.focusbyrj.app.util.backup.MaintenanceGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Receives interactive commands from Ayva's widget PendingIntents. */
class NoteWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (MaintenanceGate.isBusy || MaintenanceGate.recoveryRequired) {
            Toast.makeText(context, "Data maintenance is in progress. Please try again shortly.", Toast.LENGTH_SHORT).show()
            return
        }
        val appContext = context.applicationContext
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val noteId = intent.getLongExtra(NoteWidgetProvider.EXTRA_NOTE_ID, -1L)
        val itemId = intent.getStringExtra(NoteWidgetProvider.EXTRA_ITEM_ID)
        val actionType = intent.getStringExtra(NoteWidgetProvider.EXTRA_ACTION_TYPE)

        if (intent.action == NoteWidgetProvider.ACTION_TOGGLE_ITEM && actionType == NoteWidgetProvider.ACTION_TYPE_EDIT) {
            if (noteId > 0) {
                val editor = Intent(context, QuickEditNoteActivity::class.java).apply {
                    putExtra(QuickEditNoteActivity.EXTRA_NOTE_ID, noteId)
                    putExtra(QuickEditNoteActivity.EXTRA_TARGET_ITEM_ID, itemId)
                    putExtra(QuickEditNoteActivity.EXTRA_APPWIDGET_ID, widgetId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                try {
                    context.startActivity(editor)
                } catch (_: RuntimeException) {
                    Toast.makeText(context, "Open Ayva to edit this note.", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                MaintenanceGate.shared {
                    when (intent.action) {
                        NoteWidgetProvider.ACTION_TOGGLE_ITEM -> {
                            if (noteId <= 0 || itemId.isNullOrBlank()) return@shared
                            val noteDao = NoteDatabase.getInstance(appContext).noteDao()
                            val edited = noteDao.editChecklistItem(noteId, itemId, remove = actionType == NoteWidgetProvider.ACTION_TYPE_REMOVE)
                            NotesViewModel.latestNotesCache.remove(noteId)
                            if (edited == null) {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(appContext, "That item changed. The widget will refresh.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        NoteWidgetProvider.ACTION_PREV_NOTE, NoteWidgetProvider.ACTION_NEXT_NOTE -> {
                            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@shared
                            val config = NoteWidgetConfigHelper.getConfig(appContext, widgetId)
                            val notes = NoteWidgetConfigHelper.matchingNotes(NoteDatabase.getInstance(appContext).noteDao(), config)
                            if (notes.isNotEmpty() && config == NoteWidgetConfigHelper.getConfig(appContext, widgetId)) {
                                val current = NoteWidgetConfigHelper.getCurrentNoteId(appContext, widgetId)
                                val index = notes.indexOfFirst { it.id == current }.takeIf { it >= 0 }
                                    ?: NoteWidgetConfigHelper.getCurrentIndex(appContext, widgetId)
                                val step = if (intent.action == NoteWidgetProvider.ACTION_NEXT_NOTE) 1 else -1
                                val next = Math.floorMod(index.toLong() + step, notes.size.toLong()).toInt()
                                NoteWidgetConfigHelper.setCurrentIndex(appContext, widgetId, next)
                                NoteWidgetConfigHelper.setCurrentNoteId(appContext, widgetId, notes[next].id)
                            }
                        }
                        NoteWidgetProvider.ACTION_CYCLE_FILTER -> {
                            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@shared
                            val config = NoteWidgetConfigHelper.getConfig(appContext, widgetId)
                            NoteWidgetConfigHelper.setFilterMode(appContext, widgetId, config.filterMode.next())
                            NoteWidgetConfigHelper.setCurrentIndex(appContext, widgetId, 0)
                            NoteWidgetConfigHelper.setCurrentNoteId(appContext, widgetId, null)
                        }
                    }
                }
                if (intent.action == NoteWidgetProvider.ACTION_TOGGLE_ITEM) NoteWidgetProvider.updateAllWidgets(appContext)
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val update = NoteWidgetProvider.updateWidget(appContext, AppWidgetManager.getInstance(appContext), widgetId)
                    withTimeoutOrNull(3_000) { update.join() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("NoteWidget", "Widget action failed", error)
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, "Could not update the note widget. Please try again.", Toast.LENGTH_SHORT).show()
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
