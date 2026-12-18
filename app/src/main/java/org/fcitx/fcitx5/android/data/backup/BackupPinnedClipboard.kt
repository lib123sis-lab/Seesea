// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Portable live pinned rows only; never copies a Room database or device-specific row IDs. */
object BackupPinnedClipboard {
    const val LIMIT = 2 * 1024 * 1024
    @Serializable data class Item(val text: String, val pinned: Boolean, val deleted: Boolean,
                                  val timestamp: Long, val type: String, val sensitive: Boolean)
    @Serializable private data class Document(val schemaVersion: Int, val entries: List<Item>)
    private val json = Json { encodeDefaults = true }

    fun readPayload(backup: InspectedBackup): ByteArray {
        val entry = backup.manifest.entries.single { it.root == BackupRoot.PINNED_CLIPBOARD }
        require(entry.path == "pinned.json" && entry.bytes in 0..LIMIT.toLong()) { "钉住内容清单不合法" }
        val file = requireNotNull(backup.files["entries/pinned-clipboard/pinned.json"])
        require(file.isFile && file.absoluteFile == file.canonicalFile) { "钉住内容路径不合法" }
        val output = java.io.ByteArrayOutputStream()
        file.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                require(n <= LIMIT - output.size()) { "钉住内容清单过大" }
                output.write(buffer, 0, n)
            }
        }
        val bytes = output.toByteArray()
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        require(bytes.size.toLong() == entry.bytes && hash == entry.sha256) { "钉住内容已变化，请重新选择备份" }
        decode(bytes)
        return bytes
    }

    private fun validate(entries: List<Item>) {
        require(entries.size <= 10000) { "钉住内容过多，请分批备份" }
        for (item in entries) {
            require(item.pinned && !item.deleted && item.timestamp >= -1 &&
                item.type.length in 1..128 && item.type.none { it.code < 32 || it.code == 127 }) { "钉住内容格式不兼容" }
            require(item.text.length <= LIMIT) { "钉住内容过大" }
        }
    }

    fun encode(items: List<Item>): ByteArray {
        val entries = items.filter { it.pinned && !it.deleted }
        validate(entries)
        // Bound raw text before serialization to avoid an unbounded intermediate JSON allocation.
        var textBytes = 0L
        for (entry in entries) {
            textBytes += entry.text.toByteArray(Charsets.UTF_8).size
            require(textBytes <= LIMIT) { "钉住内容超过备份大小限制" }
        }
        val bytes = json.encodeToString(Document(1, entries)).toByteArray(Charsets.UTF_8)
        require(bytes.size <= LIMIT) { "钉住内容超过备份大小限制" }
        return bytes
    }

    fun decode(bytes: ByteArray): List<Item> {
        require(bytes.size <= LIMIT) { "钉住内容超过备份大小限制" }
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("钉住内容编码不合法") }
        val document = json.decodeFromString<Document>(text)
        require(document.schemaVersion == 1) { "不支持的钉住内容格式" }
        validate(document.entries)
        return document.entries
    }
}
