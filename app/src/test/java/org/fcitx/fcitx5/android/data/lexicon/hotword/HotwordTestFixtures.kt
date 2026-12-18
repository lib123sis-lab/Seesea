/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lexicon.hotword

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Shared fixtures for the hotword pack tests: a valid three-entry pack, plus helpers to build
 * broken variants (bad digest, bad word count, extra zip entry, ...).
 */
internal object HotwordTestFixtures {

    const val DEFAULT_ID = "penguin-hotword-zh"

    val DEFAULT_WORDS: ByteArray = wordsText(
        "行吧\txingba\t1.0\t网络",
        "星巴克\txingbake\t0.9\t品牌",
        "杭州\thangzhou\t1.2\t地名",
    )

    fun wordsText(vararg lines: String): ByteArray = buildString {
        append("# word\tpinyin\tweight\tcategory\n")
        for (line in lines) append(line).append('\n')
    }.toByteArray(Charsets.UTF_8)

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (byte in digest) out.append("%02x".format(byte))
        return out.toString()
    }

    fun countWords(words: ByteArray): Int = words.toString(Charsets.UTF_8)
        .lineSequence()
        .count { it.isNotBlank() && !it.startsWith("#") }

    fun manifestJson(
        id: String = DEFAULT_ID,
        name: String = "企鹅热词包（中文）",
        version: String = "1.0.0",
        formatVersion: Int = 1,
        wordCount: Int = 3,
        words: ByteArray = DEFAULT_WORDS,
        sha256: String = sha256(words),
        bytes: Long = words.size.toLong(),
    ): String = """
        {
          "format": "hotword-pack/v1",
          "formatVersion": $formatVersion,
          "id": "$id",
          "name": "$name",
          "version": "$version",
          "wordCount": $wordCount,
          "files": {
            "words.tsv": {
              "sha256": "$sha256",
              "bytes": $bytes
            }
          },
          "bytes": $bytes
        }
    """.trimIndent()

    fun zip(
        dest: File,
        manifest: String? = manifestJson(),
        words: ByteArray? = DEFAULT_WORDS,
        extra: Map<String, ByteArray> = emptyMap(),
    ): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            if (manifest != null) writeEntry(zip, "manifest.json", manifest.toByteArray(Charsets.UTF_8))
            if (words != null) writeEntry(zip, "words.tsv", words)
            for ((name, bytes) in extra) writeEntry(zip, name, bytes)
        }
        return dest
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }
}

/** Writes a ready-to-load pack directory, for repository tests that do not exercise the installer. */
internal fun writePackDir(
    root: File,
    words: ByteArray = HotwordTestFixtures.DEFAULT_WORDS,
    manifest: String = HotwordTestFixtures.manifestJson(
        words = words,
        wordCount = HotwordTestFixtures.countWords(words),
    ),
    id: String = HotwordTestFixtures.DEFAULT_ID,
): File {
    val dir = File(root, id)
    dir.mkdirs()
    File(dir, HotwordPackFormats.MANIFEST_FILE).writeText(manifest, Charsets.UTF_8)
    File(dir, HotwordPackFormats.WORDS_FILE).writeBytes(words)
    return dir
}
