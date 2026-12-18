// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon.pack

import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Installs a local `penguin-lexicon-v1.zip` (SAF picker, share sheet, adb push, ...).
 *
 * The archive is copied to a temporary file, optionally verified against [expectedSha256] and
 * unpacked into a staging directory. Only after the manifest and row count validate is the
 * staging directory renamed to `<root>/<packId>/<version>/`; any failure removes the staging
 * directory and keeps the previously installed version untouched.
 */
class LexiconPackImporter(
    private val root: File,
    private val appVersionCode: Int
) {
    fun importFile(source: File, packId: String, expectedSha256: String? = null): LexiconPack =
        source.inputStream().use { importStream(it, packId, expectedSha256) }

    fun importStream(source: InputStream, packId: String, expectedSha256: String? = null): LexiconPack {
        require(LexiconPack.ID_PATTERN.matches(packId)) { "invalid pack id '$packId'" }
        require(root.exists() || root.mkdirs()) { "cannot create pack root $root" }
        val temp = File(root, ".import-${UUID.randomUUID()}.tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            temp.outputStream().use { output ->
                DigestInputStream(source, digest).use { input -> input.copyTo(output) }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!expectedSha256.isNullOrBlank()) {
                require(actualSha.equals(expectedSha256, ignoreCase = true)) {
                    "sha256 mismatch: expected $expectedSha256, got $actualSha"
                }
            }
            return install(temp, packId)
        } finally {
            temp.delete()
        }
    }

    private fun install(archive: File, packId: String): LexiconPack {
        val staging = File(root, ".staging-${UUID.randomUUID()}")
        try {
            require(staging.mkdirs()) { "cannot create staging directory $staging" }
            var manifest: LexiconPackManifest? = null
            var sawWords = false
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when (entry.name) {
                        LexiconPack.MANIFEST_FILE -> {
                            val raw = zip.readBytes()
                            manifest = LexiconPackManifest.parse(raw.toString(Charsets.UTF_8))
                            File(staging, LexiconPack.MANIFEST_FILE).writeBytes(raw)
                        }
                        LexiconPack.WORDS_FILE -> {
                            sawWords = true
                            File(staging, LexiconPack.WORDS_FILE).outputStream().use { zip.copyTo(it) }
                        }
                        else -> throw IllegalArgumentException("unexpected zip entry '${entry.name}'")
                    }
                    zip.closeEntry()
                }
            }
            val parsed = manifest ?: throw IllegalArgumentException("archive is missing ${LexiconPack.MANIFEST_FILE}")
            require(sawWords) { "archive is missing ${LexiconPack.WORDS_FILE}" }
            require(parsed.minAppVersion <= appVersionCode) {
                "pack requires app version ${parsed.minAppVersion}, running $appVersionCode"
            }
            val words = File(staging, LexiconPack.WORDS_FILE)
            val rows = countRows(words)
            require(rows == parsed.wordCount) {
                "wordCount mismatch: manifest ${parsed.wordCount}, archive $rows"
            }
            val finalDir = File(File(root, packId), parsed.version.toString())
            installAtomically(staging, finalDir)
            return LexiconPack(packId, finalDir, parsed)
        } catch (t: Throwable) {
            staging.deleteRecursively()
            throw t
        }
    }

    private fun countRows(words: File): Int {
        var count = 0
        words.bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine()?.trimEnd('\r') ?: break
                if (line.isBlank() || line.startsWith("#")) continue
                val columns = line.split('\t')
                if (columns.size < 3 || columns[0].isEmpty() || columns[1].isEmpty()) continue
                if (columns[2].toIntOrNull() == null) continue
                count++
            }
        }
        return count
    }

    private fun installAtomically(staging: File, finalDir: File) {
        finalDir.parentFile?.let { require(it.exists() || it.mkdirs()) { "cannot create $it" } }
        val backup = File(finalDir.parentFile, ".${finalDir.name}.backup-${UUID.randomUUID()}")
        var hasBackup = false
        try {
            if (finalDir.exists()) {
                require(finalDir.renameTo(backup)) { "cannot move old pack out of the way" }
                hasBackup = true
            }
            require(staging.renameTo(finalDir)) { "cannot move staging pack into place" }
            if (hasBackup) backup.deleteRecursively()
        } catch (t: Throwable) {
            if (!finalDir.exists() && hasBackup) backup.renameTo(finalDir)
            throw t
        }
    }
}
