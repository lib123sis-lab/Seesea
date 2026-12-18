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

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Why a pack directory did not match its manifest. */
internal enum class NineKeyPackProblem {
    MISSING_T9A,
    MISSING_IDX,
    SIZE_MISMATCH,
    T9A_SHA256_MISMATCH,
    IDX_SHA256_MISMATCH,
    IDX_UNREADABLE,
    IDX_NOT_BINARY,
    CONTAINER_MISMATCH,
    BUCKET_OUT_OF_RANGE,
    BUCKET_UNREADABLE,
}

/**
 * Verifies an unpacked `ninekey-pack/v1` directory against its manifest.
 *
 * This is the only place allowed to declare a pack *usable*. It reuses the loader's own index
 * and bucket parsers ([NineKeyAllIndex], [NineKeyAllBinary]) instead of re-implementing the
 * binary format, so "the verifier passed" and "the loader can read it" cannot drift apart.
 *
 * Hashing 25 MB costs ~100 ms; [NineKeyPackStore] therefore only checks sizes on the keyboard
 * startup path and leaves the full check to install time and to the settings page's status line.
 */
internal object NineKeyPackVerifier {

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

    /** Parse a pack's `t9-all.idx`; null when the header or every bucket record is invalid. */
    fun readIndex(idx: File): NineKeyAllIndex? = runCatching {
        idx.bufferedReader(Charsets.UTF_8).useLines { lines -> NineKeyAllIndex.parse(lines) }
    }.getOrNull()

    /**
     * @return null when the pack is usable, otherwise the first problem found
     * @param checkHashes false skips both SHA-256 digests (startup path: sizes + headers only)
     */
    fun verify(
        packDir: File,
        manifest: NineKeyPackManifest,
        checkHashes: Boolean = true,
    ): NineKeyPackProblem? {
        val t9a = File(packDir, NineKeyPackFormats.T9A_FILE)
        if (!t9a.isFile) return NineKeyPackProblem.MISSING_T9A
        val idx = File(packDir, NineKeyPackFormats.IDX_FILE)
        if (!idx.isFile) return NineKeyPackProblem.MISSING_IDX

        val t9aBytes = t9a.length()
        val idxBytes = idx.length()
        if (t9aBytes + idxBytes != manifest.bytes) return NineKeyPackProblem.SIZE_MISMATCH

        if (checkHashes) {
            if (!sha256(t9a).equals(manifest.t9aSha256, ignoreCase = true)) {
                return NineKeyPackProblem.T9A_SHA256_MISMATCH
            }
            if (!sha256(idx).equals(manifest.idxSha256, ignoreCase = true)) {
                return NineKeyPackProblem.IDX_SHA256_MISMATCH
            }
        }

        val index = readIndex(idx) ?: return NineKeyPackProblem.IDX_UNREADABLE
        if (!index.binary) return NineKeyPackProblem.IDX_NOT_BINARY
        val container = index.container
        if (container != NineKeyPackFormats.T9A_FILE) {
            return NineKeyPackProblem.CONTAINER_MISMATCH
        }
        for (bucket in index.allBuckets()) {
            if (bucket.offset < 0 || bucket.length <= 0 ||
                bucket.offset + bucket.length > t9aBytes
            ) {
                return NineKeyPackProblem.BUCKET_OUT_OF_RANGE
            }
        }
        val probe = index.firstBucket() ?: return NineKeyPackProblem.IDX_UNREADABLE
        val probeBytes = readRange(t9a, probe.offset, probe.length)
            ?: return NineKeyPackProblem.BUCKET_OUT_OF_RANGE
        if (runCatching { NineKeyBucketDecoder.decode(probeBytes) }.getOrNull() == null) {
            return NineKeyPackProblem.BUCKET_UNREADABLE
        }
        return null
    }

    private fun readRange(file: File, offset: Long, length: Int): ByteArray? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            val buffer = ByteArray(length)
            var read = 0
            while (read < length) {
                val step = raf.read(buffer, read, length - read)
                if (step < 0) return null
                read += step
            }
            buffer
        }
    }.getOrNull()
}
