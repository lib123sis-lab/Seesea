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

import org.fcitx.fcitx5.android.data.lexicon.pack.MiniJson
import java.io.File

/**
 * Fixed shape of a `hotword-pack/v1` archive.
 *
 * A pack is exactly two zip entries: [MANIFEST_FILE] and [WORDS_FILE]. Anything else is rejected
 * at import time – the repository only ever reads those two names, so accepting extra bytes would
 * only make an unchecked payload look legitimate.
 */
internal object HotwordPackFormats {

    const val FORMAT = "hotword-pack/v1"

    /** Only schema version 1 exists; a newer pack must be rejected, not guessed at. */
    const val FORMAT_VERSION = 1

    const val MANIFEST_FILE = "manifest.json"
    const val WORDS_FILE = "words.tsv"

    /** `<id>.meta` next to the pack directory records the installed version for the UI. */
    const val RECEIPT_SUFFIX = ".meta"

    val ENTRIES = setOf(MANIFEST_FILE, WORDS_FILE)

    val ID_PATTERN = Regex("[a-z0-9][a-z0-9._-]{0,63}")
    val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    val VERSION_PATTERN = Regex("[0-9][0-9A-Za-z._-]{0,31}")

    /** 8 MiB is the whole budget of the feature; the generated pack is ~35 KiB. */
    const val MAX_PACK_BYTES = 8L * 1024 * 1024

    /** words.tsv alone may not exceed the pack budget either. */
    const val MAX_WORDS_BYTES = 8L * 1024 * 1024

    const val MAX_NAME_CHARS = 64
    const val MAX_WORD_COUNT = 200_000
}

/** Why a manifest was rejected. Each value maps to a user-visible message in the settings page. */
internal enum class HotwordPackReject {
    MALFORMED_JSON,
    MISSING_FIELD,
    BAD_FORMAT,
    UNSUPPORTED_FORMAT_VERSION,
    BAD_ID,
    BAD_NAME,
    BAD_VERSION,
    BAD_WORD_COUNT,
    BAD_SHA256,
    BAD_BYTES,
    BAD_FILE_TABLE,
}

internal sealed class HotwordPackManifestResult {
    data class Parsed(val manifest: HotwordPackManifest) : HotwordPackManifestResult()
    data class Rejected(val reason: HotwordPackReject) : HotwordPackManifestResult()
}

/**
 * Parsed and validated `manifest.json` of a hotword pack.
 *
 * Validation happens here and nowhere else: the installer, the repository and the settings page
 * all consume [HotwordPackManifestResult.Parsed] instances, so an unvalidated manifest cannot
 * reach the loader by accident.
 */
internal data class HotwordPackManifest(
    val id: String,
    val name: String,
    val version: String,
    val formatVersion: Int,
    val wordCount: Int,
    val wordsSha256: String,
    val wordsBytes: Long,
    val bytes: Long,
) {

    val format: String get() = HotwordPackFormats.FORMAT

    /** True when the payload actually adds up to [bytes]; a cheap pre-check for the verifier. */
    fun sizeMatches(packDir: File): Boolean {
        val words = File(packDir, HotwordPackFormats.WORDS_FILE)
        return words.isFile && words.length() == wordsBytes
    }

    companion object {

        /**
         * @param expectedId when set, the pack must carry exactly this id (the import UI knows
         *   which pack the user picked); a mismatch is reported as [HotwordPackReject.BAD_ID]
         * @return never null – malformed input is a [HotwordPackManifestResult.Rejected]
         */
        fun parse(json: String, expectedId: String? = null): HotwordPackManifestResult {
            val root = runCatching { MiniJson.parseObject(json) }.getOrNull()
                ?: return reject(HotwordPackReject.MALFORMED_JSON)

            val format = root["format"] as? String
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (format != HotwordPackFormats.FORMAT) return reject(HotwordPackReject.BAD_FORMAT)

            val formatVersion = asLong(root["formatVersion"])
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (formatVersion != HotwordPackFormats.FORMAT_VERSION.toLong()) {
                return reject(HotwordPackReject.UNSUPPORTED_FORMAT_VERSION)
            }

            val id = root["id"] as? String ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (!HotwordPackFormats.ID_PATTERN.matches(id)) return reject(HotwordPackReject.BAD_ID)
            if (expectedId != null && expectedId != id) return reject(HotwordPackReject.BAD_ID)

            val name = (root["name"] as? String)?.trim()
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (name.isEmpty() || name.length > HotwordPackFormats.MAX_NAME_CHARS) {
                return reject(HotwordPackReject.BAD_NAME)
            }

            val version = root["version"] as? String
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (!HotwordPackFormats.VERSION_PATTERN.matches(version)) {
                return reject(HotwordPackReject.BAD_VERSION)
            }

            val wordCount = asLong(root["wordCount"])
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (wordCount < 1 || wordCount > HotwordPackFormats.MAX_WORD_COUNT) {
                return reject(HotwordPackReject.BAD_WORD_COUNT)
            }

            val bytes = asLong(root["bytes"])
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (bytes <= 0 || bytes > HotwordPackFormats.MAX_PACK_BYTES) {
                return reject(HotwordPackReject.BAD_BYTES)
            }

            val files = root["files"] as? Map<*, *>
                ?: return reject(HotwordPackReject.BAD_FILE_TABLE)
            val words = files[HotwordPackFormats.WORDS_FILE] as? Map<*, *>
                ?: return reject(HotwordPackReject.BAD_FILE_TABLE)

            val sha256 = (words["sha256"] as? String)?.lowercase()
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (!HotwordPackFormats.SHA256_PATTERN.matches(sha256)) {
                return reject(HotwordPackReject.BAD_SHA256)
            }

            val wordsBytes = asLong(words["bytes"])
                ?: return reject(HotwordPackReject.MISSING_FIELD)
            if (wordsBytes <= 0 || wordsBytes > HotwordPackFormats.MAX_WORDS_BYTES) {
                return reject(HotwordPackReject.BAD_BYTES)
            }
            // The manifest may announce extra payloads later; it may never understate words.tsv.
            if (bytes < wordsBytes) return reject(HotwordPackReject.BAD_BYTES)

            return HotwordPackManifestResult.Parsed(
                HotwordPackManifest(
                    id = id,
                    name = name,
                    version = version,
                    formatVersion = formatVersion.toInt(),
                    wordCount = wordCount.toInt(),
                    wordsSha256 = sha256,
                    wordsBytes = wordsBytes,
                    bytes = bytes,
                )
            )
        }

        private fun reject(reason: HotwordPackReject) = HotwordPackManifestResult.Rejected(reason)

        /** MiniJson returns integers as Long; tolerate Int and whole Doubles for hand-written packs. */
        private fun asLong(value: Any?): Long? = when (value) {
            is Long -> value
            is Int -> value.toLong()
            is Double -> if (value.isFinite() && value % 1.0 == 0.0) value.toLong() else null
            else -> null
        }
    }
}
