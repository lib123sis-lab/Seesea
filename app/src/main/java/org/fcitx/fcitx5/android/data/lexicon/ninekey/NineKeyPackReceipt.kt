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

import java.io.File

/**
 * `<id>.sha256` receipt written next to an installed pack.
 *
 * The receipt is what makes the *installed* state machine decidable without hashing 25 MB on
 * every keyboard start: the loader compares the recorded file sizes with the files on disk and
 * only trusts a pack whose receipt agrees. The digests are copied from the manifest so the
 * settings page can re-run the expensive check on demand
 * ([NineKeyPackVerifier.verify]).
 *
 * The format is deliberately a flat `key=value` list: one line per field, `#` starts a comment.
 * It is parsed by hand so a truncated or hand-edited receipt simply fails to parse and the pack
 * is treated as not installed.
 */
internal data class NineKeyPackReceipt(
    val id: String,
    val t9aSha256: String,
    val idxSha256: String,
    val t9aBytes: Long,
    val idxBytes: Long,
    val bytes: Long,
    val installedAtMs: Long,
) {

    val totalBytes: Long get() = t9aBytes + idxBytes

    companion object {
        private const val HEADER = "ninekey-pack-receipt/v1"

        fun write(root: File, manifest: NineKeyPackManifest, t9aBytes: Long, idxBytes: Long,
                  installedAtMs: Long): File {
            val receipt = NineKeyPackReceipt(
                id = manifest.id,
                t9aSha256 = manifest.t9aSha256,
                idxSha256 = manifest.idxSha256,
                t9aBytes = t9aBytes,
                idxBytes = idxBytes,
                bytes = manifest.bytes,
                installedAtMs = installedAtMs,
            )
            val file = File(root, manifest.id + NineKeyPackFormats.RECEIPT_SUFFIX)
            file.writeText(receipt.encode(), Charsets.UTF_8)
            return file
        }

        fun read(file: File): NineKeyPackReceipt? {
            if (!file.isFile) return null
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            return parse(raw)
        }

        fun parse(raw: String): NineKeyPackReceipt? {
            val fields = HashMap<String, String>()
            var header = false
            for (line in raw.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                if (!header) {
                    if (trimmed != HEADER) return null
                    header = true
                    continue
                }
                val eq = trimmed.indexOf('=')
                if (eq <= 0) return null
                fields[trimmed.substring(0, eq)] = trimmed.substring(eq + 1)
            }
            if (!header) return null
            val id = fields["id"]?.takeIf { NineKeyPackFormats.ID_PATTERN.matches(it) } ?: return null
            val t9aSha = fields["t9aSha256"]?.takeIf {
                NineKeyPackFormats.SHA256_PATTERN.matches(it)
            } ?: return null
            val idxSha = fields["idxSha256"]?.takeIf {
                NineKeyPackFormats.SHA256_PATTERN.matches(it)
            } ?: return null
            val t9aBytes = fields["t9aBytes"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val idxBytes = fields["idxBytes"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val bytes = fields["bytes"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val installedAt = fields["installedAt"]?.toLongOrNull() ?: return null
            return NineKeyPackReceipt(id, t9aSha, idxSha, t9aBytes, idxBytes, bytes, installedAt)
        }
    }

    fun encode(): String = buildString {
        append(HEADER).append('\n')
        append("id=").append(id).append('\n')
        append("t9aSha256=").append(t9aSha256).append('\n')
        append("idxSha256=").append(idxSha256).append('\n')
        append("t9aBytes=").append(t9aBytes).append('\n')
        append("idxBytes=").append(idxBytes).append('\n')
        append("bytes=").append(bytes).append('\n')
        append("installedAt=").append(installedAtMs).append('\n')
    }
}
