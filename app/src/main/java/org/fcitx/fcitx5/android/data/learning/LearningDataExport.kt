// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.utils.AtomicFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** One user-data file inside [LearningDataArchive]. */
@Serializable
internal data class LearningFileEntry(
    val kind: String,
    val path: String,
    val size: Long,
    val sha256: String,
    val base64: String
)

/** Versioned, self-describing learning-data archive. */
@Serializable
internal data class LearningDataArchive(
    val schemaVersion: Int,
    val exportedAt: Long,
    val files: List<LearningFileEntry>
)

/**
 * Exports the small, user-owned learning files into one versioned JSON document.
 *
 * The caller supplies the two real storage roots so this class stays Android-free and host-testable:
 * - [externalFilesDir] is `Context.getExternalFilesDir(null)` (pinyin + English user files);
 * - [filesDir] is `Context.filesDir` (correction rejection memory).
 *
 * Missing source files are simply omitted. The archive can therefore contain zero files; import
 * leaves every existing target untouched in that case. This is deliberate: an empty device must not
 * make an import destructive.
 */
class LearningDataExport(
    private val externalFilesDir: File,
    private val filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** Builds the in-memory archive; no file is written. */
    internal fun buildArchive(): LearningDataArchive {
        var total = 0L
        val files = SOURCES.mapNotNull { source ->
            val file = source.resolve(externalFilesDir, filesDir)
            if (!file.isFile) return@mapNotNull null
            require(file.length() <= MAX_FILE_BYTES) { "学习数据文件过大：${source.kind}" }
            val bytes = file.readBytes()
            require(bytes.size <= MAX_FILE_BYTES) { "学习数据文件过大：${source.kind}" }
            total += bytes.size
            require(total <= MAX_TOTAL_BYTES) { "学习数据总大小超过限制" }
            LearningFileEntry(
                kind = source.kind,
                path = source.path,
                size = bytes.size.toLong(),
                sha256 = LearningDataDigest.sha256(bytes),
                base64 = LearningBase64.encode(bytes)
            )
        }
        return LearningDataArchive(
            schemaVersion = SCHEMA_VERSION,
            exportedAt = clock(),
            files = files
        )
    }

    /**
     * Builds the archive and writes it into [outputDir], returning the created file.
     *
     * The file is written through [AtomicFiles.writeText] so a killed process cannot leave a
     * half-written JSON document. Existing archives with the same timestamp get a numeric suffix.
     */
    fun exportTo(outputDir: File): File {
        val archive = buildArchive()
        require(outputDir.isDirectory || outputDir.mkdirs()) { "无法创建导出目录：${outputDir.path}" }
        val text = JSON.encodeToString(archive)
        var sequence = 0
        while (true) {
            val suffix = if (sequence == 0) "" else "-$sequence"
            val target = File(outputDir, "learning-data-${archive.exportedAt}$suffix.json")
            if (target.exists()) {
                sequence++
                continue
            }
            require(AtomicFiles.writeText(target, text)) { "无法写入学习数据导出文件" }
            return target
        }
    }

    internal data class Source(val kind: String, val path: String) {
        fun resolve(externalFilesDir: File, filesDir: File): File =
            if (path.startsWith("data/")) File(externalFilesDir, path) else File(filesDir, path)
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_FILE_BYTES = 32 * 1024 * 1024
        const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
        const val CORRECTION_REJECTIONS = "correction-rejections.tsv"

        internal val SOURCES = listOf(
            Source("pinyin.user.dict", "data/pinyin/user.dict"),
            Source("pinyin.user.history", "data/pinyin/user.history"),
            Source("pinyin.customphrase", "data/pinyin/customphrase"),
            Source("english.hidden.words", "data/english/hidden-words.txt"),
            Source("correction.rejections", CORRECTION_REJECTIONS)
        )

        internal val JSON = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = false
        }
    }
}

/** SHA-256 and standard Base64 helpers shared by export/import. */
internal object LearningDataDigest {
    private const val HEX = "0123456789abcdef"

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xff
                append(HEX[value ushr 4])
                append(HEX[value and 0x0f])
            }
        }
    }
}

/**
 * Small standard Base64 implementation.
 *
 * `android.util.Base64` is not available in host JVM tests and `java.util.Base64` needs API 26,
 * while this module supports API 23. The decoder rejects malformed padding rather than silently
 * repairing it, because a repair could hide archive corruption.
 */
internal object LearningBase64 {
    private const val TABLE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val REVERSE = IntArray(128) { -1 }.also { table ->
        TABLE.forEachIndexed { index, char -> table[char.code] = index }
    }

    fun encode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index < bytes.size) {
            val b0 = bytes[index++].toInt() and 0xff
            val b1 = if (index < bytes.size) (bytes[index++].toInt() and 0xff) else -1
            val b2 = if (index < bytes.size) (bytes[index++].toInt() and 0xff) else -1
            out.append(TABLE[b0 ushr 2])
            out.append(TABLE[((b0 and 0x03) shl 4) or (if (b1 >= 0) b1 ushr 4 else 0)])
            out.append(
                if (b1 >= 0) TABLE[((b1 and 0x0f) shl 2) or (if (b2 >= 0) b2 ushr 6 else 0)]
                else '='
            )
            out.append(if (b2 >= 0) TABLE[b2 and 0x3f] else '=')
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray {
        require(text.length % 4 == 0) { "Base64 长度不合法" }
        if (text.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream(text.length / 4 * 3)
        var index = 0
        while (index < text.length) {
            val c0 = decodeChar(text[index])
            val c1 = decodeChar(text[index + 1])
            val c2 = text[index + 2]
            val c3 = text[index + 3]
            out.write((c0 shl 2) or (c1 ushr 4))
            when {
                c2 == '=' -> {
                    require(c3 == '=' && index + 4 == text.length) { "Base64 填充位置不合法" }
                }
                c3 == '=' -> {
                    require(index + 4 == text.length) { "Base64 填充位置不合法" }
                    val value = decodeChar(c2)
                    out.write(((c1 and 0x0f) shl 4) or (value ushr 2))
                }
                else -> {
                    val value2 = decodeChar(c2)
                    val value3 = decodeChar(c3)
                    out.write(((c1 and 0x0f) shl 4) or (value2 ushr 2))
                    out.write(((value2 and 0x03) shl 6) or value3)
                }
            }
            index += 4
        }
        return out.toByteArray()
    }

    private fun decodeChar(char: Char): Int {
        require(char.code < REVERSE.size && REVERSE[char.code] >= 0) { "Base64 字符不合法" }
        return REVERSE[char.code]
    }
}
