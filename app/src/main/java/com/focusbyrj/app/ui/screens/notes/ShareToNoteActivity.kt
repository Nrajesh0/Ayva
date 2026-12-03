/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.ui.screens.notes

import com.focusbyrj.app.ui.security.installOverlayTouchProtection
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusbyrj.app.util.backup.MaintenanceGate
import com.focusbyrj.app.ui.security.installScreenCaptureProtection

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.focusbyrj.app.MainActivity
import com.focusbyrj.app.data.note.ChecklistItem
import com.focusbyrj.app.data.note.NoteDatabase
import com.focusbyrj.app.data.note.NoteEntity
import com.focusbyrj.app.data.note.NoteImageHelper
import com.focusbyrj.app.ui.navigation.Screen
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import com.focusbyrj.app.widget.NoteWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

class ShareToNoteActivity : ComponentActivity() {
    private val draft by viewModels<SharedNoteDraft>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installOverlayTouchProtection()
        installScreenCaptureProtection()

        val action = intent?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            finish()
            return
        }

        val mimeType = intent.type?.lowercase()
        if (mimeType != null && !mimeType.startsWith("text/") && !mimeType.startsWith("image/")) {
            finish()
            return
        }

        val parsed = try {
            KeepNoteShareParser.parseIntent(intent)
        } catch (error: Exception) {
            android.widget.Toast.makeText(this, error.message ?: "Could not read shared note", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }

        draft.initialize(parsed)
        setContent {
            FocusByRjTheme {
                ShareToNoteOverlay(
                    draft = draft,
                    onDismiss = { finish() },
                    onNoteSaved = { savedId, openInApp ->
                        if (openInApp) {
                            val mainIntent = Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra("navigate_to", Screen.Empty.route)
                                putExtra("open_note_id", savedId)
                            }
                            startActivity(mainIntent)
                        }
                        finish()
                    }
                )
            }
        }
    }
}

internal class SharedNoteDraft : ViewModel() {
    private var initialized = false
    var title by mutableStateOf("")
    var content by mutableStateOf("")
    var isChecklist by mutableStateOf(false)
    val checklistItems = mutableStateListOf<ChecklistItem>()
    val imageUris = mutableStateListOf<Uri>()
    var colorKey by mutableStateOf("default")
    var saving by mutableStateOf(false)
        private set
    var saved by mutableStateOf<Pair<Long, Boolean>?>(null)
        private set
    var error by mutableStateOf<String?>(null)

    fun initialize(note: ParsedSharedNote) {
        if (initialized) return
        title = note.title
        content = note.content
        isChecklist = note.isChecklist
        checklistItems.addAll(note.checklistItems)
        imageUris.addAll(note.imageUris)
        initialized = true
    }

    fun submit(context: Context, openInApp: Boolean) {
        if (saving || saved != null) return
        saving = true
        val draftTitle = title
        val draftContent = content
        val asChecklist = isChecklist
        val items = checklistItems.toList()
        val images = imageUris.toList()
        val selectedColor = colorKey
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    MaintenanceGate.shared {
                        saveImportedNote(context.applicationContext, draftTitle, draftContent, asChecklist, items, images, selectedColor)
                    }
                }
                saved = id to openInApp
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Import failed."
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun ShareToNoteOverlay(
    draft: SharedNoteDraft,
    onDismiss: () -> Unit,
    onNoteSaved: (savedId: Long, openInApp: Boolean) -> Unit
) {
    val context = LocalContext.current
    var title by draft::title
    var content by draft::content
    var isChecklist by draft::isChecklist
    var selectedColorKey by draft::colorKey
    val checklistItems = draft.checklistItems
    val imageUris = draft.imageUris
    val isSaving = draft.saving
    var showColorPicker by remember { mutableStateOf(false) }

    fun submit(open: Boolean) = draft.submit(context, open)
    BackHandler(enabled = isSaving) {}
    LaunchedEffect(draft.saved) { draft.saved?.let { (id, open) -> onNoteSaved(id, open) } }
    LaunchedEffect(draft.error) {
        draft.error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        draft.error = null
    }

    val colorTheme = KeepColorPalette.getColor(selectedColorKey)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val cardBg = colorTheme.resolveBackgroundColor(isDark)
    val textColor = colorTheme.resolveTextColor(isDark)
    val secondaryText = colorTheme.resolveSecondaryTextColor(isDark)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (!isSaving) onDismiss() }
            )
            .imePadding()
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* consume clicks */ }
                ),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = BorderStroke(1.dp, colorTheme.resolveBorderColor(isDark)),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (imageUris.isNotEmpty()) Icons.Filled.Image else Icons.Filled.FormatListBulleted,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Import to Focus Notes",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = textColor
                            )
                            Text(
                                text = if (imageUris.isNotEmpty()) "Shared Note • ${imageUris.size} Image${if (imageUris.size > 1) "s" else ""}" else "Shared from Google Keep",
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryText
                            )
                        }
                    }

                    IconButton(
                        onClick = { if (!isSaving) onDismiss() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close",
                            tint = secondaryText
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable Content
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    // Title field
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        placeholder = { Text("Note Title", color = secondaryText) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = textColor),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        )
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = secondaryText.copy(alpha = 0.2f)
                    )

                    // Attached Images Horizontal Carousel
                    if (imageUris.isNotEmpty()) {
                        Text(
                            text = "Attached Images (${imageUris.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = secondaryText,
                            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp)
                        )

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            items(imageUris) { uri ->
                                Box(
                                    modifier = Modifier
                                        .size(90.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, secondaryText.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(uri)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = "Shared Image",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )

                                    // Remove button on each image thumbnail
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.65f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                            .clickable { imageUris.remove(uri) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Remove image",
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    // Checklist or Plain Note Content
                    if (isChecklist) {
                        Text(
                            text = "Checklist Items (${checklistItems.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = secondaryText,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            checklistItems.forEachIndexed { index, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            checklistItems[index] = item.copy(isChecked = !item.isChecked)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (item.isChecked) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (item.isChecked) MaterialTheme.colorScheme.primary else secondaryText,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = item.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (item.isChecked) secondaryText else textColor,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = content,
                            onValueChange = { content = it },
                            placeholder = { Text("Note content...", color = secondaryText) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 100.dp, max = 220.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = textColor),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent
                            )
                        )
                    }

                    // Color Palette Selector
                    AnimatedVisibility(visible = showColorPicker) {
                        Column(modifier = Modifier.padding(top = 12.dp)) {
                            Text(
                                text = "Choose Note Color",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = secondaryText,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 4.dp)
                            ) {
                                items(KeepColorPalette.allColors) { paletteItem ->
                                    val isSelected = paletteItem.key.equals(selectedColorKey, ignoreCase = true)
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(paletteItem.swatchColor)
                                            .border(
                                                width = if (isSelected) 2.dp else 1.dp,
                                                color = if (isSelected) MaterialTheme.colorScheme.primary else secondaryText.copy(alpha = 0.3f),
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                selectedColorKey = paletteItem.key
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = "Selected",
                                                tint = Color.Black.copy(alpha = 0.8f),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = secondaryText.copy(alpha = 0.15f))
                Spacer(modifier = Modifier.height(10.dp))

                // Bottom Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Color Picker toggle button
                    IconButton(
                        onClick = { showColorPicker = !showColorPicker },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Palette,
                            contentDescription = "Change color",
                            tint = secondaryText
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { if (!isSaving) onDismiss() },
                            enabled = !isSaving
                        ) {
                            Text("Cancel", color = secondaryText)
                        }

                        // Save Note silently (stays in Keep)
                        Button(
                            onClick = {
                                submit(false)
                            },
                            enabled = !isSaving,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save")
                            }
                        }

                        // Save and open in app
                        Button(
                            onClick = {
                                submit(true)
                            },
                            enabled = !isSaving,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open")
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun saveImportedNote(
    context: Context,
    title: String,
    content: String,
    isChecklist: Boolean,
    checklistItems: List<ChecklistItem>,
    imageUris: List<Uri>,
    colorKey: String
): Long {
    // 1. Process & securely copy images into internal storage
    val localImagePaths = NoteImageHelper.processAndSaveMultipleImages(context, imageUris)
    val imagesJson = JSONArray().apply {
        localImagePaths.forEach { put(it) }
    }.toString()

    // 2. Format checklist JSON
    val checklistJson = if (isChecklist) ChecklistItem.listToJson(checklistItems) else "[]"

    // 3. Fallback title if completely empty
    val finalTitle = title.trim().ifBlank {
        if (isChecklist && checklistItems.isNotEmpty()) {
            checklistItems.first().text.take(30)
        } else if (content.isNotBlank()) {
            content.lines().firstOrNull { it.isNotBlank() }?.take(30) ?: "Imported Note"
        } else if (localImagePaths.isNotEmpty()) {
            "Photo Note"
        } else {
            "Imported Note"
        }
    }

    val noteEntity = NoteEntity(
        title = finalTitle,
        content = if (!isChecklist) content else "",
        isChecklist = isChecklist,
        checklistJson = checklistJson,
        colorKey = colorKey,
        isPinned = false,
        isArchived = false,
        isTrashed = false,
        labelsJson = "[]",
        imageUrisJson = imagesJson,
        audioUrisJson = "[]",
        createdAt = System.currentTimeMillis(),
        updatedAt = System.currentTimeMillis()
    )

    val savedId = try {
        NoteDatabase.getInstance(context).noteDao().insertNote(noteEntity)
    } catch (error: Exception) {
        com.focusbyrj.app.data.note.MediaRetirement.retire(localImagePaths.toSet())
        throw error
    }
    NotesViewModel.latestNotesCache[savedId] = noteEntity.copy(id = savedId)

    // Notify widgets
    runCatching { NoteWidgetProvider.updateAllWidgets(context) }

    return savedId
}
