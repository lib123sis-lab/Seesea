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

/** Why an unpacked pack directory is not usable. */
internal enum class HotwordPackProblem {
    MISSING_MANIFEST,
    BAD_MANIFEST,
    MISSING_WORDS,
    SIZE_MISMATCH,
    WORDS_SHA256_MISMATCH,
    WORDS_UNREADABLE,
    WORD_COUNT_MISMATCH,
}

/**
 * Verifies an unpacked `hotword-pack/v1` directory against its manifest.
 *
 * This is the only place allowed to declare a pack *usable*. It parses the payload with
 * [HotwordTsv] – the same parser the repository uses – so "the verifier passed" and "the
 * repository can read it" cannot drift apart.
 */
internal object HotwordPackVerifier {

    /** SHA-256 of [file] as lowercase hex. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val bytes = digest.digest()
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) out.append("%02x".format(byte))
        return out.toString()
    }

    /**
     * Read and parse `words.tsv`; null when the file is missing, oversized or malformed.
     *
     * A broken payload must not be able to masquerade as an empty pack: callers treat null as
     * "fall back to the builtin table".
     */
    fun readWords(words: File): List<Hotword>? {
        if (!words.isFile || words.length() <= 0) return null
        if (words.length() > HotwordPackFormats.MAX_WORDS_BYTES) return null
        return runCatching {
            words.bufferedReader(Charsets.UTF_8).use { reader -> HotwordTsv.parse(reader.readText()) }
        }.getOrNull()
    }

    /**
     * @param checkHashes false skips the SHA-256 digest of the payload (cheap startup path)
     * @return null when the pack is usable, otherwise the first problem found
     */
    fun verify(
        packDir: File,
        manifest: HotwordPackManifest,
        checkHashes: Boolean = true,
    ): HotwordPackProblem? {
        if (!File(packDir, HotwordPackFormats.MANIFEST_FILE).isFile) {
            return HotwordPackProblem.MISSING_MANIFEST
        }
        val words = File(packDir, HotwordPackFormats.WORDS_FILE)
        if (!words.isFile) return HotwordPackProblem.MISSING_WORDS
        if (words.length() != manifest.wordsBytes) return HotwordPackProblem.SIZE_MISMATCH
        // v1 carries a single payload, so the announced total must equal the words table too.
        if (manifest.bytes != manifest.wordsBytes) return HotwordPackProblem.SIZE_MISMATCH
        if (checkHashes && sha256(words) != manifest.wordsSha256) {
            return HotwordPackProblem.WORDS_SHA256_MISMATCH
        }
        val entries = readWords(words) ?: return HotwordPackProblem.WORDS_UNREADABLE
        if (entries.size != manifest.wordCount) return HotwordPackProblem.WORD_COUNT_MISMATCH
        return null
    }
}
