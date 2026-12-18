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
import java.util.UUID
import java.util.zip.ZipFile

/** Failure modes of [NineKeyPackInstaller.install]. */
internal sealed class NineKeyPackInstallResult {
    data class Installed(val id: String, val manifest: NineKeyPackManifest) :
        NineKeyPackInstallResult()

    /** The manifest itself is not a `ninekey-pack/v1` manifest. */
    data class ManifestRejected(val reason: NineKeyPackReject) : NineKeyPackInstallResult()

    /** The manifest is fine but the payload is missing, truncated or corrupt. */
    data class PayloadRejected(val problem: NineKeyPackProblem) : NineKeyPackInstallResult()

    /** The zip is not a plain 3-entry pack (traversal, extra entries, oversized, unreadable). */
    data class ZipRejected(val reason: NineKeyPackZipReject) : NineKeyPackInstallResult()

    /** Disk-level failure; the previously installed pack (if any) is still in place. */
    data object IoFailed : NineKeyPackInstallResult()
}

internal enum class NineKeyPackZipReject {
    TOO_LARGE,
    UNREADABLE,
    UNEXPECTED_ENTRY,
    MISSING_MANIFEST,
    CONTENT_TOO_LARGE,
}

/**
 * Installs a `ninekey-pack/v1` zip into `root/<id>/`.
 *
 * The sequence is: unpack into `root/.staging-<uuid>` → validate the manifest → verify the
 * payload with [NineKeyPackVerifier] (sha256 + bytes + bucket header) → swap directories
 * (`root/<id>` → `root/<id>.old`, staging → `root/<id>`) → write `<id>.sha256` receipt →
 * delete `old`. Every failure before the swap only deletes the staging directory, and a failure
 * *during* the swap moves the old directory back, so the previously installed pack survives.
 *
 * Admission is by manifest whitelist + sha256 + bytes only: no arbitrary zip is ever unpacked
 * into a loadable location ([NineKeyPackFormats.ENTRIES] is the full allow-list of names).
 */
internal object NineKeyPackInstaller {

    fun install(
        root: File,
        zip: File,
        expectedId: String? = null,
        now: () -> Long = System::currentTimeMillis,
    ): NineKeyPackInstallResult {
        if (!zip.isFile) return NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.UNREADABLE)
        if (zip.length() > NineKeyPackFormats.MAX_PACK_BYTES) {
            return NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.TOO_LARGE)
        }
        if (!root.isDirectory && !root.mkdirs()) return NineKeyPackInstallResult.IoFailed

        val staging = File(root, ".staging-" + UUID.randomUUID())
        if (staging.exists()) staging.deleteRecursively()
        if (!staging.mkdirs()) return NineKeyPackInstallResult.IoFailed

        val unzip = runCatching { unzip(zip, staging) }
            .getOrElse {
                staging.deleteRecursively()
                return NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.UNREADABLE)
            }
        if (unzip != null) {
            staging.deleteRecursively()
            return NineKeyPackInstallResult.ZipRejected(unzip)
        }

        val manifestFile = File(staging, NineKeyPackFormats.MANIFEST_FILE)
        if (!manifestFile.isFile) {
            staging.deleteRecursively()
            return NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.MISSING_MANIFEST)
        }
        val manifestText = runCatching { manifestFile.readText(Charsets.UTF_8) }.getOrNull()
        if (manifestText == null) {
            staging.deleteRecursively()
            return NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.UNREADABLE)
        }
        val manifest = when (
            val parsed = NineKeyPackManifest.parse(manifestText, expectedId)
        ) {
            is NineKeyPackManifestResult.Parsed -> parsed.manifest
            is NineKeyPackManifestResult.Rejected -> {
                staging.deleteRecursively()
                return NineKeyPackInstallResult.ManifestRejected(parsed.reason)
            }
        }

        val problem = NineKeyPackVerifier.verify(staging, manifest, checkHashes = true)
        if (problem != null) {
            staging.deleteRecursively()
            return NineKeyPackInstallResult.PayloadRejected(problem)
        }

        val target = File(root, manifest.id)
        val backup = File(root, manifest.id + ".old")
        val swapped = runCatching { swap(staging, target, backup) }.getOrElse { false }
        if (!swapped) {
            runCatching { restore(target, backup) }
            staging.deleteRecursively()
            return NineKeyPackInstallResult.IoFailed
        }

        val receipt = runCatching {
            NineKeyPackReceipt.write(
                root, manifest,
                File(target, NineKeyPackFormats.T9A_FILE).length(),
                File(target, NineKeyPackFormats.IDX_FILE).length(),
                now(),
            )
        }.getOrNull()
        if (receipt == null) {
            // The payload is in place but unverifiable across restarts: undo the whole install.
            runCatching { remove(target, backup) }
            return NineKeyPackInstallResult.IoFailed
        }
        backup.deleteRecursively()
        return NineKeyPackInstallResult.Installed(manifest.id, manifest)
    }

    /** @return null on success, otherwise why the zip was refused */
    private fun unzip(zip: File, staging: File): NineKeyPackZipReject? {
        // ZipFile reads the central directory, so a truncated or non-zip file is rejected here.
        // ZipInputStream would instead accept such a file as an empty archive (no entries, no
        // exception), which used to surface as a misleading "manifest missing" error.
        val archive = runCatching { ZipFile(zip) }.getOrNull()
            ?: return NineKeyPackZipReject.UNREADABLE
        archive.use { file ->
            var total = 0L
            for (entry in file.entries()) {
                if (entry.isDirectory) continue
                val name = entry.name
                if (name !in NineKeyPackFormats.ENTRIES) {
                    return NineKeyPackZipReject.UNEXPECTED_ENTRY
                }
                val out = File(staging, name)
                file.getInputStream(entry).use { input ->
                    out.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > NineKeyPackFormats.MAX_PACK_BYTES + SLACK_BYTES) {
                                return NineKeyPackZipReject.CONTENT_TOO_LARGE
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun swap(staging: File, target: File, backup: File): Boolean {
        backup.deleteRecursively()
        if (target.exists()) {
            if (!target.renameTo(backup)) return false
        }
        if (!staging.renameTo(target)) {
            // Put the old pack back before reporting failure.
            if (backup.exists()) backup.renameTo(target)
            return false
        }
        return true
    }

    private fun restore(target: File, backup: File) {
        if (!target.exists() && backup.exists()) backup.renameTo(target)
    }

    private fun remove(target: File, backup: File) {
        target.deleteRecursively()
        if (backup.exists()) backup.renameTo(target)
    }

    /** Slack for `manifest.json` on top of the payload byte budget. */
    private const val SLACK_BYTES = 1L * 1024 * 1024
}
