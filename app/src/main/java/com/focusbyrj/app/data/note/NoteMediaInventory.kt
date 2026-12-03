package com.focusbyrj.app.data.note

import android.net.Uri
import com.focusbyrj.app.util.crypto.VaultPayloadEncryptor
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Strict ownership/backup inventory, independent of the deliberately lenient display parser. */
internal object NoteMediaInventory {
    private val knownBlockTypes = setOf(
        "text", "table", "horizontal_rule", "code", "math", "callout", "quote",
        "outline", "embed", "attachment", "image"
    )

    fun isExternalReference(value: String): Boolean {
        if ("://" !in value) return false
        val uri = Uri.parse(value)
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "https", "http" -> !uri.host.isNullOrBlank()
            "content" -> !uri.authority.isNullOrBlank()
            else -> false
        }
    }

    fun paths(raw: NoteEntity, vaultKey: ByteArray? = null): Set<String> {
        val note = if (VaultPayloadEncryptor.isVaultEncrypted(raw)) {
            val key = vaultKey?.copyOf() ?: error("Vault references are locked")
            try {
                when (val result = VaultPayloadEncryptor.tryDecryptNotePayload(raw, key)) {
                    is VaultPayloadEncryptor.DecryptionResult.Success -> result.note
                    else -> error("Vault references cannot be authenticated")
                }
            } finally { key.fill(0) }
        } else raw
        val paths = linkedSetOf<String>()
        fun add(value: String) {
            if (value.isNotBlank() && !isExternalReference(value)) paths.add(value)
        }
        for (text in listOf(note.imageUrisJson, note.audioUrisJson)) {
            val array = JSONArray(text.ifBlank { "[]" })
            for (i in 0 until array.length()) {
                require(array.get(i) is String) { "Media reference must be a string" }
                add(array.getString(i))
            }
        }
        remapContent(note.content) { add(it); it }
        return paths
    }

    /** Rewrite only URI fields; preserve surrounding text and all other JSON properties. */
    fun remapContent(content: String, transform: (String) -> String): String {
        val output = StringBuilder()
        var cursor = 0
        for ((start, end, isNative) in NoteContentFormat.payloads(content)) {
            val original = content.substring(start, end)
            val payload = original.trim()
            val root: Any = if (payload.startsWith("[")) JSONArray(payload) else JSONObject(payload)
            val blocks = if (root is JSONArray) root else {
                root as JSONObject
                if (root.has("blocks")) root.getJSONArray("blocks") else JSONArray().put(root)
            }
            var changed = false
            for (i in 0 until blocks.length()) {
                val block = blocks.getJSONObject(i)
                val type = if (!isNative && !block.has("type") && !block.has("uri") &&
                    (block.opt("content") is String || block.opt("text") is String)
                ) "text" else block.getString("type")
                require(type in knownBlockTypes) {
                    "Cannot verify attachments in an unknown note block format"
                }
                if (type == "image" || type == "attachment" || block.has("uri")) {
                    require(block.get("uri") is String) { "Media block URI must be a string" }
                    val before = block.getString("uri")
                    val after = if (before.isBlank()) before else transform(before)
                    if (after != before) { block.put("uri", after); changed = true }
                }
            }
            output.append(content, cursor, start)
            output.append(if (changed) root.toString() else original)
            cursor = end
        }
        return if (cursor == 0) content else output.append(content, cursor, content.length).toString()
    }
}
