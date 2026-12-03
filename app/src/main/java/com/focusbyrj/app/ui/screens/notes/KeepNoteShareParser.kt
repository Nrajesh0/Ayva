/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.ui.screens.notes

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.focusbyrj.app.data.note.ChecklistItem
import java.util.UUID

data class ParsedSharedNote(
    val title: String,
    val content: String,
    val isChecklist: Boolean,
    val checklistItems: List<ChecklistItem>,
    val imageUris: List<Uri>
)

object KeepNoteShareParser {

    const val MAX_ATTACHED_IMAGES = 50
    const val MAX_CHECKLIST_ITEMS = 500

    private val CHECKED_REGEX = Regex("""^(\s*[-*•]?\s*(☑|\[[xX]\]|\([xX]\))\s*)(.*)$""")
    private val UNCHECKED_REGEX = Regex("""^(\s*[-*•]?\s*(☐|\[\s*\]|\(\s*\))\s*)(.*)$""")
    private val BULLET_REGEX = Regex("""^(\s*[-*•]\s+)(.*)$""")

    fun parseIntent(intent: Intent?): ParsedSharedNote {
        if (intent == null) {
            return ParsedSharedNote(title = "", content = "", isChecklist = false, checklistItems = emptyList(), imageUris = emptyList())
        }
        return try {
            val rawSubject = kotlin.runCatching {
                (
                    intent.getStringExtra(Intent.EXTRA_SUBJECT)
                        ?: intent.getStringExtra(Intent.EXTRA_TITLE)
                        ?: intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
                        ?: intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString()
                )?.trim()
            }.getOrNull()

            var rawText: String? = null

            // 1. Check EXTRA_TEXT (String or CharSequence)
            kotlin.runCatching {
                val extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                if (extraText != null && extraText.isNotBlank()) {
                    rawText = extraText.toString().trim()
                }
            }

            // 2. Check EXTRA_HTML_TEXT
            if (rawText.isNullOrBlank()) {
                kotlin.runCatching {
                    val htmlText = intent.getStringExtra(Intent.EXTRA_HTML_TEXT)
                    if (!htmlText.isNullOrBlank()) {
                        rawText = android.text.Html.fromHtml(htmlText, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                    }
                }
            }

            // 3. Check ClipData item text or HTML
            if (rawText.isNullOrBlank()) {
                kotlin.runCatching {
                    intent.clipData?.let { clipData ->
                        for (i in 0 until clipData.itemCount) {
                            val item = clipData.getItemAt(i)
                            val itemText = item.text?.toString() ?: item.htmlText?.let {
                                android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
                            }
                            if (!itemText.isNullOrBlank()) {
                                rawText = itemText.trim()
                                break
                            }
                        }
                    }
                }
            }

            // 4. Check data string if it's not a content/file URI
            if (rawText.isNullOrBlank() && intent.data != null) {
                kotlin.runCatching {
                    val scheme = intent.data?.scheme
                    if (scheme != "content" && scheme != "file") {
                        rawText = intent.dataString
                    }
                }
            }

            val hasSharedText = !rawText.isNullOrBlank() && intent.type?.startsWith("text/", ignoreCase = true) == true
            val imageUris = extractImageUris(intent, ignoreInvalidClipUris = hasSharedText)

            parseContent(rawSubject, rawText, imageUris)
        } catch (error: Exception) {
            throw IllegalArgumentException(error.message ?: "Could not read shared content", error)
        }
    }

    fun extractImageUris(intent: Intent, ignoreInvalidClipUris: Boolean = false): List<Uri> {
        val uris = mutableListOf<Uri>()

        // 1. Single stream
        kotlin.runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
            } else {
                @Suppress("DEPRECATION")
                (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)?.let { uris.add(it) }
            }
        }

        // 2. Multiple streams
        kotlin.runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.filterNotNull()?.let { uris.addAll(it) }
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.filterNotNull()?.let { uris.addAll(it) }
            }
        }

        // 3. ClipData
        kotlin.runCatching {
            intent.clipData?.let { clipData ->
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i).uri?.let { uri ->
                        if (!uris.contains(uri) && (!ignoreInvalidClipUris || isSafeShareUri(uri))) {
                            uris.add(uri)
                        }
                    }
                }
            }
        }

        require(uris.all(::isSafeShareUri)) { "A shared file could not be opened. Choose the files again." }
        return uris.distinct()
    }

    /**
     * Security validation for incoming share URIs to defend against intent redirection,
     * path traversal, and unauthorized local file access.
     */
    fun isSafeShareUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        // Strictly allow only content:// and android.resource:// schemes
        if (scheme != "content" && scheme != "android.resource") {
            return false
        }

        // Reject self-referential FileProvider URIs to prevent internal cache/private file reflection
        val authority = uri.authority?.lowercase().orEmpty()
        if (authority.contains("focusbyrj") && authority.contains("fileprovider")) {
            return false
        }

        // Reject path traversal attacks in URI string representation
        val uriStr = uri.toString()
        if (uriStr.contains("../") || uriStr.contains("..\\") || uriStr.contains("%2e%2e")) {
            return false
        }

        return true
    }

    fun parseContent(rawSubject: String?, rawText: String?, imageUris: List<Uri> = emptyList()): ParsedSharedNote {
        require(imageUris.size <= MAX_ATTACHED_IMAGES) { "Share up to $MAX_ATTACHED_IMAGES images at a time." }
        val lines = rawText?.lines()?.map { it.trimEnd() } ?: emptyList()
        val nonEmptyLines = lines.filter { it.isNotBlank() }

        var finalTitle = rawSubject.orEmpty().trim()
        var remainingLines = lines

        // If an explicit subject was provided:
        // Google Keep often sets EXTRA_SUBJECT = Title and EXTRA_TEXT = "Title\n\nBody" OR EXTRA_TEXT = "Body"
        if (finalTitle.isNotBlank()) {
            if (nonEmptyLines.isNotEmpty() && nonEmptyLines.first().trim() == finalTitle) {
                // The first non-empty line duplicates the subject/title, remove it from body
                var removed = false
                remainingLines = lines.filter { line ->
                    if (!removed && line.trim() == finalTitle) {
                        removed = true
                        false
                    } else {
                        true
                    }
                }
            }
        } else if (nonEmptyLines.isNotEmpty()) {
            // No explicit subject provided: extract title from first line if it looks like a heading or if there are multiple lines
            val firstLine = nonEmptyLines.first().trim()
            val isFirstLineChecklist = isChecklistLine(firstLine)

            if (!isFirstLineChecklist && nonEmptyLines.size > 1 && firstLine.length <= 100) {
                finalTitle = firstLine
                // Remove the first non-empty line
                var removed = false
                remainingLines = lines.filter { line ->
                    if (!removed && line.trim() == firstLine) {
                        removed = true
                        false
                    } else {
                        true
                    }
                }
            } else if (!isFirstLineChecklist && nonEmptyLines.size == 1) {
                // Only 1 single line shared. If it's short and images exist, treat as title; otherwise treat as note content
                if (firstLine.length <= 60 && imageUris.isNotEmpty()) {
                    finalTitle = firstLine
                    remainingLines = emptyList()
                } else {
                    // Let it be the body content
                    finalTitle = ""
                    remainingLines = lines
                }
            }
        }

        // Check if remaining lines form a checklist
        val remainingNonEmpty = remainingLines.filter { it.isNotBlank() }
        val checklistCount = remainingNonEmpty.count { isChecklistLine(it) }
        val hasCheckboxes = if (remainingNonEmpty.size == 1) {
            checklistCount == 1
        } else if (remainingNonEmpty.size > 1) {
            checklistCount >= 2 && checklistCount >= (remainingNonEmpty.size + 1) / 2
        } else {
            false
        }

        if (hasCheckboxes) {
            require(remainingNonEmpty.size <= MAX_CHECKLIST_ITEMS) { "Share up to $MAX_CHECKLIST_ITEMS checklist items at a time." }
            val items = mutableListOf<ChecklistItem>()
            for (line in remainingLines) {
                val trimmed = line.trim()
                if (trimmed.isNotBlank()) {
                    val (isChecked, cleanText) = parseChecklistLine(trimmed)
                    items.add(ChecklistItem(id = UUID.randomUUID().toString(), text = cleanText, isChecked = isChecked))
                }
            }
            return ParsedSharedNote(
                title = finalTitle,
                content = "",
                isChecklist = true,
                checklistItems = items,
                imageUris = imageUris.filterNotNull().distinct()
            )
        } else {
            val body = remainingLines.joinToString("\n").trim()
            // If both title and body are blank, but images exist
            val resolvedTitle = if (finalTitle.isBlank() && body.isBlank() && imageUris.isNotEmpty()) {
                "Imported Image Note"
            } else {
                finalTitle
            }

            return ParsedSharedNote(
                title = resolvedTitle,
                content = body,
                isChecklist = false,
                checklistItems = emptyList(),
                imageUris = imageUris
            )
        }
    }

    private fun isChecklistLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isBlank()) return false
        return CHECKED_REGEX.matches(trimmed) || UNCHECKED_REGEX.matches(trimmed)
    }

    private fun parseChecklistLine(line: String): Pair<Boolean, String> {
        val checkedMatch = CHECKED_REGEX.matchEntire(line)
        if (checkedMatch != null) {
            val itemText = checkedMatch.groupValues[3].trim()
            return true to itemText
        }

        val uncheckedMatch = UNCHECKED_REGEX.matchEntire(line)
        if (uncheckedMatch != null) {
            val itemText = uncheckedMatch.groupValues[3].trim()
            return false to itemText
        }

        val bulletMatch = BULLET_REGEX.matchEntire(line)
        if (bulletMatch != null) {
            val itemText = bulletMatch.groupValues[2].trim()
            return false to itemText
        }

        return false to line.trim()
    }
}
