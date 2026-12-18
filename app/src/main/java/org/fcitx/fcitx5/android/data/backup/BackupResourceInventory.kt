// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

/** Read-only public resource inventory: never recovers/installs a pack or copies its bytes into a backup. */
object BackupResourceInventory {
    enum class Kind(val prefix: String) { GAME("optional-game-"), DOWNLOAD("optional-download-") }
    data class Definition(val kind: Kind, val id: String, val revision: String, val bytes: Long, val sha256: String)
    @Serializable private data class PresentFile(val filename: String, val bytes: Long, val sha256: String?,
        val matchesCurrentVersion: Boolean, val enabledByFilename: Boolean)
    @Serializable private data class OptionalDictionary(val kind: String, val id: String, val revision: String,
        val expectedBytes: Long, val expectedSha256: String, val conflict: Boolean, val files: List<PresentFile>)
    @Serializable private data class Inventory(val schemaVersion: Int, val packagedIndexSha256: String,
        val packagedIndexMeaning: String, val packagedAssets: Map<String, String>, val optionalDictionaries: List<OptionalDictionary>)

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(n <= 64L * 1024 * 1024 - total) { "资源文件在清单生成期间变大" }
                total += n; hash.update(buffer, 0, n)
            }
        }
        return hex(hash.digest())
    }
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    fun encode(externalFiles: File, descriptor: ByteArray, definitions: List<Definition>): ByteArray {
        require(descriptor.size <= 2 * 1024 * 1024 && definitions.size <= 128) { "资源清单过大" }
        val index = Json.parseToJsonElement(descriptor.toString(Charsets.UTF_8)).jsonObject.getValue("files").jsonObject
        val packaged = index.mapValues { it.value.jsonPrimitive.content }.filter { (name, hash) ->
            listOf("dictionaries/", "handwriting/", "voice/").any(name::startsWith) && hash.matches(Regex("[a-f0-9]{64}"))
        }.toSortedMap()
        val root = externalFiles.canonicalFile
        val directory = File(root, "data/pinyin/dictionaries")
        var ancestor = directory
        while (ancestor != root) {
            require(ancestor.canonicalFile == ancestor.absoluteFile) { "资源目录包含链接或越界路径" }
            ancestor = ancestor.parentFile ?: throw IllegalArgumentException("资源目录越界")
        }
        val seen = hashSetOf<String>()
        val packs = definitions.sortedWith(compareBy({ it.kind.ordinal }, { it.id })).map { definition ->
            require(definition.id.matches(Regex("[a-z0-9][a-z0-9-]{0,63}")) &&
                definition.sha256.matches(Regex("[a-f0-9]{64}")) && definition.bytes in 1..64L * 1024 * 1024 &&
                definition.revision.length in 1..128 && seen.add(definition.kind.name + "/" + definition.id)) { "资源定义不合法或重复" }
            val files = listOf(".dict", ".dict.disable").mapNotNull { suffix ->
                val file = File(directory, definition.kind.prefix + definition.id + suffix)
                require(file.canonicalFile == file.absoluteFile) { "资源文件包含链接或越界路径" }
                if (!file.exists()) return@mapNotNull null
                require(file.isFile) { "资源路径不是普通文件" }
                val bytes = file.length()
                val hash = if (bytes <= 64L * 1024 * 1024) digest(file) else null
                require(file.length() == bytes) { "资源在清单生成期间变化，请重试" }
                PresentFile(file.name, bytes, hash, bytes == definition.bytes && hash == definition.sha256, suffix == ".dict")
            }
            OptionalDictionary(definition.kind.name.lowercase(), definition.id, definition.revision,
                definition.bytes, definition.sha256, files.size > 1, files)
        }
        val inventory = Inventory(1, hex(MessageDigest.getInstance("SHA-256").digest(descriptor)),
            "Packaged asset index only; does not assert runtime model readiness or supported language directions.", packaged, packs)
        return Json.encodeToString(inventory).toByteArray(Charsets.UTF_8).also { require(it.size <= 2 * 1024 * 1024) { "资源清单过大" } }
    }
}
