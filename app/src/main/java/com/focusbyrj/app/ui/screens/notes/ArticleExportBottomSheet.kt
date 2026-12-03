/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.ui.screens.notes

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FilePresent
import androidx.compose.material.icons.outlined.Html
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusbyrj.app.data.note.ChecklistItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleExportBottomSheet(
    title: String,
    blocks: List<NotesnookBlock>,
    content: String,
    hasImageAttachments: Boolean = false,
    labels: List<String> = emptyList(),
    isChecklist: Boolean = false,
    checklistItems: List<ChecklistItem> = emptyList(),
    isDark: Boolean,
    isArchived: Boolean = false,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val containerBg = if (isDark) Color(0xFF14161B) else MaterialTheme.colorScheme.surfaceContainerHigh
    val textColor = if (isDark) Color.White else Color(0xFF1A1C20)
    val subTextColor = if (isDark) Color(0xFF9AA0A6) else Color(0xFF5F6368)
    val accentColor = Color(0xFF22C55E)

    var selectedFormat by remember { mutableStateOf(ExportFormat.PDF) }

    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    var confirmPublicDownload by remember { mutableStateOf(false) }
    val activeTextPreview by produceState<Pair<ExportFormat, String>?>(null, selectedFormat, title, blocks, content, labels, isChecklist, checklistItems) {
        val format = selectedFormat
        value = if (format.isBinary) null else try {
            withContext(Dispatchers.Default) {
                format to String(
                    ArticleExporter.generateExportBytes(format, title, blocks, content, labels, isChecklist, checklistItems),
                    Charsets.UTF_8
                )
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("ArticleExport", "Could not prepare preview", error)
            format to ""
        }
    }
    val preview = activeTextPreview?.takeIf { it.first == selectedFormat }?.second
    fun export(download: Boolean) {
        if (exporting) return
        val format = selectedFormat
        exporting = true
        scope.launch {
            try {
                if (download) ArticleExporter.saveToDownloads(context, format, title, blocks, content, labels, isChecklist, checklistItems)
                else ArticleExporter.shareExportedFile(context, format, title, blocks, content, labels, isChecklist, checklistItems)
            } finally {
                exporting = false
            }
        }
    }

    if (confirmPublicDownload) {
        AlertDialog(
            onDismissRequest = { confirmPublicDownload = false },
            title = { Text("Download archived note?") },
            text = { Text("This creates an unencrypted document in Downloads. It stays there after you lock the archive.") },
            confirmButton = {
                TextButton(onClick = { confirmPublicDownload = false; export(download = true) }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { confirmPublicDownload = false }) { Text("Cancel") } }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = containerBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .testTag("article_export_sheet")
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Publish,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Export Document",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = textColor
                        )
                        Text(
                            text = "Export as PDF, Word DOCX, Markdown, or HTML",
                            style = MaterialTheme.typography.bodySmall,
                            color = subTextColor
                        )
                    }
                }

                IconButton(onClick = onDismiss) {
                    Icon(imageVector = Icons.Filled.Close, contentDescription = "Close", tint = subTextColor)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (hasImageAttachments || blocks.any { it is NotesnookBlock.Image || it is NotesnookBlock.Attachment }) {
                Text("This document exports text. Use a full backup to include the original media files.",
                    style = MaterialTheme.typography.bodySmall)
            }
            // Format Selection Chips (Horizontal Scrollable)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val formats = listOf(
                    Triple(ExportFormat.PDF, "PDF (.pdf)", Icons.Outlined.PictureAsPdf),
                    Triple(ExportFormat.MARKDOWN, "Markdown (.md)", Icons.Outlined.Description),
                    Triple(ExportFormat.MARKDOWN_FRONTMATTER, "MD + Frontmatter", Icons.Outlined.FilePresent),
                    Triple(ExportFormat.DOCX, "Word (.docx)", Icons.Outlined.Description),
                    Triple(ExportFormat.HTML, "HTML (.html)", Icons.Outlined.Html),
                    Triple(ExportFormat.PLAIN_TEXT, "Plain Text", Icons.Outlined.TextFields)
                )

                formats.forEach { (fmt, label, icon) ->
                    val isSelected = selectedFormat == fmt
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedFormat = fmt },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (isSelected) accentColor else subTextColor
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accentColor.copy(alpha = 0.15f),
                            selectedLabelColor = accentColor,
                            containerColor = if (isDark) Color(0xFF1E222A) else Color(0xFFF1F5F9),
                            labelColor = textColor
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = if (isSelected) accentColor else Color.Transparent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("export_chip_${fmt.name.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Preview Box
            if (!selectedFormat.isBinary) {
                // Text Preview (MD, Frontmatter, HTML, Text)
                Surface(
                    color = if (isDark) Color(0xFF0F1115) else Color(0xFFF3F4F6),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .border(1.dp, subTextColor.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = preview?.take(12_000)?.ifBlank { "No content to preview" } ?: "Preparing preview…",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp
                            ),
                            color = textColor
                        )
                    }
                }
            } else {
                // Binary Document Card Preview (PDF & DOCX)
                Surface(
                    color = if (isDark) Color(0xFF0F1115) else Color(0xFFF3F4F6),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .border(1.dp, subTextColor.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val icon: ImageVector
                        val formatTitle: String
                        val formatDesc: String
                        val iconTint: Color

                        if (selectedFormat == ExportFormat.PDF) {
                            icon = Icons.Outlined.PictureAsPdf
                            formatTitle = "Standard A4 Vector PDF Document"
                            formatDesc = "Crisp typography, styled headings, checklists, callouts & tables with page pagination"
                            iconTint = Color(0xFFEF4444)
                        } else {
                            icon = Icons.Outlined.Description
                            formatTitle = "Microsoft Word Document (.docx)"
                            formatDesc = "OpenXML compatible document for Microsoft Word, Google Docs & LibreOffice"
                            iconTint = Color(0xFF2563EB)
                        }

                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(iconTint.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = formatTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = textColor
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = formatDesc,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                            color = subTextColor,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Action Buttons: Save to Downloads, Share File, Copy (if text)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Save to Downloads / Storage Button
                Button(
                    enabled = !exporting,
                    onClick = { if (isArchived) confirmPublicDownload = true else export(download = true) },
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_save_button")
                ) {
                    Icon(imageVector = Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Download File", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                // Share File Button
                OutlinedButton(
                    enabled = !exporting,
                    onClick = { export(download = false) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_share_button")
                ) {
                    Icon(imageVector = Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Share File", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }

            // Copy Text option for Markdown / HTML / PlainText
            if (preview != null) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        if (preview.length > 100_000) {
                            Toast.makeText(context, "This document is too large to copy. Download or share the file.", Toast.LENGTH_LONG).show()
                            return@OutlinedButton
                        }
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("Exported ${selectedFormat.displayName}", preview)
                        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(context, "Copied ${selectedFormat.displayName} to clipboard!", Toast.LENGTH_SHORT).show()
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_copy_button")
                ) {
                    Icon(imageVector = Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Copy Code to Clipboard", fontSize = 12.5.sp)
                }
            }
        }
    }
}
