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

package org.fcitx.fcitx5.android.data.lexicon.ninekey

import org.fcitx.fcitx5.android.data.lexicon.pack.MiniJson

/**
 * Fixed shape of a `ninekey-pack/v1` archive.
 *
 * A pack is exactly three zip entries: [MANIFEST_FILE], [T9A_FILE] and [IDX_FILE]. Anything
 * else is rejected at import time – the nine-key loader only ever reads those three names, so
 * accepting extra bytes would only make an unchecked payload look legitimate.
 */
internal object NineKeyPackFormats {

    /** Logical format name, repeated here so the manifest and the UI can agree on it. */
    const val FORMAT = "ninekey-pack/v1"

    /** Only schema version 1 exists; a newer pack must be rejected, not guessed at. */
    const val FORMAT_VERSION = 1

    /** Must match `tools/verify_t9_schema.py` (CAPACITY_PER_KEY). */
    const val CAPACITY_PER_KEY = 40

    /** Must match `tools/verify_t9_schema.py` (WORD_MAX_LEN). */
    const val WORD_MAX_LEN = 10

    const val MANIFEST_FILE = "manifest.json"
    const val T9A_FILE = "t9-all.t9a"
    const val IDX_FILE = "t9-all.idx"

    /** Receipt written next to the pack directory: `<id>.sha256`. */
    const val RECEIPT_SUFFIX = ".sha256"

    /** `[a-z0-9]` first, then at most 63 more of `[a-z0-9._-]`. Keeps ids path-safe. */
    val ID_PATTERN = Regex("[a-z0-9][a-z0-9._-]{0,63}")

    val SHA256_PATTERN = Regex("[0-9a-f]{64}")

    /** Rejected entries are a hard error, so this is the complete whitelist. */
    val ENTRIES = setOf(MANIFEST_FILE, T9A_FILE, IDX_FILE)

    /** Upper bound on one unpacked pack; the built-in table is ~25 MB, a pack may be larger. */
    const val MAX_PACK_BYTES = 96L * 1024 * 1024

    const val MAX_NAME_CHARS = 64

    const val MAX_CURATED_COUNT = 2_000_000
}

/** Why a manifest was refused. Kept small and explicit so tests and the UI can branch on it. */
internal enum class NineKeyPackReject {
    MALFORMED_JSON,
    MISSING_FIELD,
    BAD_ID,
    BAD_NAME,
    UNSUPPORTED_FORMAT_VERSION,
    UNSUPPORTED_CAPACITY,
    UNSUPPORTED_WORD_LEN,
    BAD_CURATED_COUNT,
    BAD_SHA256,
    BAD_BYTES,
}

/** Result of [NineKeyPackManifest.parse]. */
internal sealed class NineKeyPackManifestResult {
    data class Parsed(val manifest: NineKeyPackManifest) : NineKeyPackManifestResult()
    data class Rejected(val reason: NineKeyPackReject) : NineKeyPackManifestResult()
}

/**
 * `manifest.json` of a nine-key word pack.
 *
 * The schema mirrors `assets/usr/share/fcitx5/pinyin/descriptor.json` (formatVersion,
 * capacityPerKey, wordMaxLen, curatedCount) and adds the identity and integrity fields the
 * installer needs: [id], [name], both SHA-256 digests and the declared [bytes] total.
 *
 * The manifest alone is never trusted: [NineKeyPackVerifier] re-checks both digests, the byte
 * total, the index header and one bucket before a pack becomes visible to the loader.
 */
internal data class NineKeyPackManifest(
    val id: String,
    val name: String,
    val formatVersion: Int,
    val capacityPerKey: Int,
    val wordMaxLen: Int,
    val curatedCount: Int,
    val t9aSha256: String,
    val idxSha256: String,
    val bytes: Long,
) {

    /** True when [bytes] matches the two tables on disk. Cheap, no hashing. */
    fun sizeMatches(packDir: java.io.File): Boolean {
        val t9a = java.io.File(packDir, NineKeyPackFormats.T9A_FILE)
        val idx = java.io.File(packDir, NineKeyPackFormats.IDX_FILE)
        if (!t9a.isFile || !idx.isFile) return false
        return t9a.length() + idx.length() == bytes
    }

    companion object {

        /**
         * Parse and validate `manifest.json`.
         *
         * Every rule is a rejection, never a coercion: a pack either matches the schema exactly
         * or it is refused, because an installed-but-wrong pack would silently degrade the
         * nine-key table.
         *
         * @param expectedId when non-null the manifest id must equal it (the importer already
         *   knows which id the user asked for; this stops a pack from claiming another slot)
         */
        fun parse(json: String, expectedId: String? = null): NineKeyPackManifestResult {
            val map = runCatching { MiniJson.parseObject(json) }.getOrNull()
                ?: return NineKeyPackManifestResult.Rejected(NineKeyPackReject.MALFORMED_JSON)

            val id = map["id"] as? String ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (!NineKeyPackFormats.ID_PATTERN.matches(id)) {
                return reject(NineKeyPackReject.BAD_ID)
            }
            if (expectedId != null && id != expectedId) return reject(NineKeyPackReject.BAD_ID)

            val rawName = map["name"] as? String ?: return reject(NineKeyPackReject.MISSING_FIELD)
            val name = rawName.trim()
            if (name.isEmpty() || name.length > NineKeyPackFormats.MAX_NAME_CHARS) {
                return reject(NineKeyPackReject.BAD_NAME)
            }

            val formatVersion =
                asLong(map["formatVersion"]) ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (formatVersion != NineKeyPackFormats.FORMAT_VERSION.toLong()) {
                return reject(NineKeyPackReject.UNSUPPORTED_FORMAT_VERSION)
            }
            val capacityPerKey =
                asLong(map["capacityPerKey"]) ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (capacityPerKey != NineKeyPackFormats.CAPACITY_PER_KEY.toLong()) {
                return reject(NineKeyPackReject.UNSUPPORTED_CAPACITY)
            }
            val wordMaxLen =
                asLong(map["wordMaxLen"]) ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (wordMaxLen != NineKeyPackFormats.WORD_MAX_LEN.toLong()) {
                return reject(NineKeyPackReject.UNSUPPORTED_WORD_LEN)
            }
            val curatedCount =
                asLong(map["curatedCount"]) ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (curatedCount < 1 || curatedCount > NineKeyPackFormats.MAX_CURATED_COUNT) {
                return reject(NineKeyPackReject.BAD_CURATED_COUNT)
            }
            val t9aSha =
                (map["t9aSha256"] as? String)?.lowercase()
                    ?: return reject(NineKeyPackReject.MISSING_FIELD)
            val idxSha =
                (map["idxSha256"] as? String)?.lowercase()
                    ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (!NineKeyPackFormats.SHA256_PATTERN.matches(t9aSha) ||
                !NineKeyPackFormats.SHA256_PATTERN.matches(idxSha)
            ) {
                return reject(NineKeyPackReject.BAD_SHA256)
            }
            val bytes = asLong(map["bytes"]) ?: return reject(NineKeyPackReject.MISSING_FIELD)
            if (bytes <= 0 || bytes > NineKeyPackFormats.MAX_PACK_BYTES) {
                return reject(NineKeyPackReject.BAD_BYTES)
            }

            return NineKeyPackManifestResult.Parsed(
                NineKeyPackManifest(
                    id = id,
                    name = name,
                    formatVersion = formatVersion.toInt(),
                    capacityPerKey = capacityPerKey.toInt(),
                    wordMaxLen = wordMaxLen.toInt(),
                    curatedCount = curatedCount.toInt(),
                    t9aSha256 = t9aSha,
                    idxSha256 = idxSha,
                    bytes = bytes,
                )
            )
        }

        private fun reject(reason: NineKeyPackReject): NineKeyPackManifestResult =
            NineKeyPackManifestResult.Rejected(reason)

        /** MiniJson returns Long for integers and Double for anything with a fraction. */
        private fun asLong(value: Any?): Long? = when (value) {
            is Long -> value
            is Int -> value.toLong()
            is Double -> if (value % 1.0 == 0.0 && value >= Long.MIN_VALUE.toDouble() &&
                value <= Long.MAX_VALUE.toDouble()
            ) value.toLong() else null
            else -> null
        }
    }
}
