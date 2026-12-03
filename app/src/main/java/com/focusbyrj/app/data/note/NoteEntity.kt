/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.data.note

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@Entity(tableName = "keep_notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String = "",
    val content: String = "",
    val isChecklist: Boolean = false,
    val checklistJson: String = "[]",
    val colorKey: String = "default",
    val fontKey: String = "default",
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isTrashed: Boolean = false,
    val labelsJson: String = "[]",
    val imageUrisJson: String = "[]",
    val audioUrisJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /**
     * Timestamp (epoch ms) when this note was moved to the trash.
     * Used for 30-day auto-purge and pre-destructive-operation snapshots.
     * Null if the note has never been trashed.
     */
    val trashedAt: Long? = null,
    /**
     * Soft-deletion audit log timestamp. Set when the note is permanently
     * deleted (hard deleted from DB) — recorded in the deletion log before
     * the row is actually removed, giving a recovery window.
     * Null for active / trashed notes.
     */
    val deletedAt: Long? = null,
    val sortPosition: Long? = null,
    val legacyArticleMetadata: String? = null
) {
    fun getImageUris(): List<String> {
        if (imageUrisJson.isBlank()) return emptyList()
        val list = mutableListOf<String>()
        try {
            val jsonArray = JSONArray(imageUrisJson)
            for (i in 0 until jsonArray.length()) {
                if (jsonArray.isNull(i)) continue
                val uri = jsonArray.optString(i, "").trim()
                if (uri.isNotEmpty() && uri != "null" && !list.contains(uri)) {
                    list.add(uri)
                }
            }
        } catch (_: Exception) {}
        return list
    }

    fun getAudioUris(): List<String> {
        if (audioUrisJson.isBlank()) return emptyList()
        val list = mutableListOf<String>()
        try {
            val jsonArray = JSONArray(audioUrisJson)
            for (i in 0 until jsonArray.length()) {
                if (jsonArray.isNull(i)) continue
                val uri = jsonArray.optString(i, "").trim()
                if (uri.isNotEmpty() && uri != "null" && !list.contains(uri)) {
                    list.add(uri)
                }
            }
        } catch (_: Exception) {}
        return list
    }
    fun getChecklistItems(): List<ChecklistItem> {
        if (!isChecklist || checklistJson.isBlank()) return emptyList()
        return try {
            ChecklistItem.parseList(checklistJson)
        } catch (_: Exception) {
            content.lines().mapIndexedNotNull { index, line ->
                if (line.isBlank()) null else ChecklistItem(id = ChecklistItem.legacyId(index, line), text = line)
            }
        }
    }

    fun getLabels(): List<String> {
        if (labelsJson.isBlank()) return emptyList()
        val list = mutableListOf<String>()
        try {
            val jsonArray = JSONArray(labelsJson)
            for (i in 0 until jsonArray.length()) {
                if (jsonArray.isNull(i)) continue
                val label = jsonArray.optString(i, "").trim()
                if (label.isNotEmpty() && label != "null" && !list.contains(label)) {
                    list.add(label)
                }
            }
        } catch (_: Exception) {}
        return list
    }

    fun isEmptyNote(): Boolean {
        if (title.isNotBlank()) return false
        if (getImageUris().isNotEmpty()) return false
        if (getAudioUris().isNotEmpty()) return false
        if (getLabels().isNotEmpty()) return false
        if (isChecklist) {
            val items = getChecklistItems()
            return items.none { it.text.isNotBlank() }
        }
        // For block-serialized content (<!--NOTESNOOK_BLOCKS:{...}-->), treat a note as empty
        // only when every block is a Text block with blank text. Non-text blocks (Table, Code,
        // Image, Callout, etc.) are always considered real content.
        val blockPrefix = "<!--NOTESNOOK_BLOCKS:"
        val prefixIdx = content.indexOf(blockPrefix)
        if (prefixIdx != -1) {
            val suffixIdx = NoteContentFormat.endOfPayload(content, prefixIdx + blockPrefix.length)
            if (suffixIdx != -1) {
                val textBefore = content.substring(0, prefixIdx).trim()
                val endDelimLength = if (content.startsWith(NoteContentFormat.BLOCKS_SUFFIX, suffixIdx)) NoteContentFormat.BLOCKS_SUFFIX.length else 3
                val textAfter = if (suffixIdx + endDelimLength < content.length) {
                    content.substring(suffixIdx + endDelimLength).trim()
                } else ""
                if (textBefore.isNotBlank() || textAfter.isNotBlank()) {
                    return false
                }

                return try {
                    var jsonStr = content.substring(prefixIdx + blockPrefix.length, suffixIdx).trim()
                    if (jsonStr.endsWith(":BLOCKS_END")) {
                        jsonStr = jsonStr.removeSuffix(":BLOCKS_END").trim()
                    }
                    val root = JSONObject(jsonStr)
                    if (root.optString("subtitle").isNotBlank()) return false
                    val blocks = root.optJSONArray("blocks") ?: return false
                    var allTextEmpty = true
                    for (i in 0 until blocks.length()) {
                        val block = blocks.getJSONObject(i)
                        val type = block.optString("type", "text")
                        if (type != "text") {
                            // Any non-text block (table, code, image, etc.) counts as content
                            allTextEmpty = false
                            break
                        }
                        if (block.optString("text", "").isNotBlank()) {
                            allTextEmpty = false
                            break
                        }
                    }
                    allTextEmpty
                } catch (_: Exception) {
                    content.isBlank()
                }
            }
        }
        return content.isBlank()
    }
}

data class ChecklistItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val isChecked: Boolean = false
) {
    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("text", text)
            put("isChecked", isChecked)
        }
    }

    companion object {
        fun listToJson(items: List<ChecklistItem>): String {
            val jsonArray = JSONArray()
            items.forEach { jsonArray.put(it.toJsonObject()) }
            return jsonArray.toString()
        }

        internal fun legacyId(index: Int, text: String): String =
            UUID.nameUUIDFromBytes("$index:$text".toByteArray(Charsets.UTF_8)).toString()

        internal fun parseList(json: String): List<ChecklistItem> {
            val array = JSONArray(json)
            return (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val text = obj.optString("text", "")
                ChecklistItem(
                    id = obj.optString("id", "").ifBlank { legacyId(index, text) },
                    text = text,
                    isChecked = obj.optBoolean("isChecked", false)
                )
            }
        }

        fun listFromJson(json: String): List<ChecklistItem> =
            try { parseList(json) } catch (_: Exception) { emptyList() }
    }
}
