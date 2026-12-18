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

import timber.log.Timber
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

internal enum class HotwordPackZipReject {
    TOO_LARGE,
    UNREADABLE,
    UNEXPECTED_ENTRY,
    MISSING_MANIFEST,
    CONTENT_TOO_LARGE,
}

internal sealed class HotwordPackInstallResult {
    data class Installed(val manifest: HotwordPackManifest) : HotwordPackInstallResult()
    data class ManifestRejected(val reason: HotwordPackReject) : HotwordPackInstallResult()
    data class PayloadRejected(val problem: HotwordPackProblem) : HotwordPackInstallResult()
    data class ZipRejected(val reason: HotwordPackZipReject) : HotwordPackInstallResult()

    data object IoFailed : HotwordPackInstallResult()
}

/**
 * Installs a `hotword-pack/v1` zip below [root] (`<root>/<id>/`).
 *
 * The install is staged: the zip is unpacked into `<root>/.staging-<uuid>`, validated against
 * its manifest and only then renamed into place. The previous copy of the same id is moved to
 * `<id>.old` first and restored when the rename fails, so a failed upgrade never leaves the
 * keyboard without a working pack.
 *
 * All filesystem work is synchronous and side-effect free on failure; the caller is expected to
 * run this off the main thread.
 */
internal object HotwordPackInstaller {

    private const val SLACK_BYTES = 1L * 1024 * 1024

    fun install(
        root: File,
        zip: File,
        expectedId: String? = null,
        now: () -> Long = System::currentTimeMillis,
    ): HotwordPackInstallResult {
        if (!zip.isFile) return HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.UNREADABLE)
        if (zip.length() > HotwordPackFormats.MAX_PACK_BYTES) {
            return HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.TOO_LARGE)
        }
        if (!root.isDirectory && !root.mkdirs()) return HotwordPackInstallResult.IoFailed

        val staging = File(root, ".staging-" + UUID.randomUUID())
        if (!staging.mkdirs()) return HotwordPackInstallResult.IoFailed

        val unzipProblem = runCatching { unzip(zip, staging) }.getOrElse {
            staging.deleteRecursively()
            return HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.UNREADABLE)
        }
        if (unzipProblem != null) {
            staging.deleteRecursively()
            return HotwordPackInstallResult.ZipRejected(unzipProblem)
        }

        val manifestFile = File(staging, HotwordPackFormats.MANIFEST_FILE)
        if (!manifestFile.isFile) {
            staging.deleteRecursively()
            return HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.MISSING_MANIFEST)
        }
        val manifestText = runCatching { manifestFile.readText(Charsets.UTF_8) }.getOrNull()
        if (manifestText == null) {
            staging.deleteRecursively()
            return HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.UNREADABLE)
        }

        val parsed = HotwordPackManifest.parse(manifestText, expectedId)
        if (parsed is HotwordPackManifestResult.Rejected) {
            staging.deleteRecursively()
            return HotwordPackInstallResult.ManifestRejected(parsed.reason)
        }
        val manifest = (parsed as HotwordPackManifestResult.Parsed).manifest

        val problem = HotwordPackVerifier.verify(staging, manifest, checkHashes = true)
        if (problem != null) {
            staging.deleteRecursively()
            return HotwordPackInstallResult.PayloadRejected(problem)
        }

        val target = File(root, manifest.id)
        val backup = File(root, manifest.id + ".old")
        if (!swap(staging, target, backup)) {
            staging.deleteRecursively()
            return HotwordPackInstallResult.IoFailed
        }

        val meta = writeMeta(root, manifest, now())
        if (meta == null) {
            restore(target, backup)
            return HotwordPackInstallResult.IoFailed
        }
        backup.deleteRecursively()
        Timber.i("Hotword pack %s v%s installed (%d words)", manifest.id, manifest.version, manifest.wordCount)
        return HotwordPackInstallResult.Installed(manifest)
    }

    /**
     * @return null on success, otherwise the reason the archive was refused
     */
    private fun unzip(zip: File, staging: File): HotwordPackZipReject? {
        val archive = runCatching { ZipFile(zip) }.getOrNull()
            ?: return HotwordPackZipReject.UNREADABLE
        archive.use { file ->
            var total = 0L
            for (entry in file.entries()) {
                if (entry.isDirectory) continue
                if (entry.name !in HotwordPackFormats.ENTRIES) {
                    return HotwordPackZipReject.UNEXPECTED_ENTRY
                }
                val target = File(staging, entry.name)
                file.getInputStream(entry).use { input ->
                    target.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > HotwordPackFormats.MAX_PACK_BYTES + SLACK_BYTES) {
                                return HotwordPackZipReject.CONTENT_TOO_LARGE
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * Move the old pack away, then rename the staging directory into place.
     *
     * @return false when the staging directory could not be renamed; the backup is restored in
     *   that case and the caller only has to delete the staging directory
     */
    private fun swap(staging: File, target: File, backup: File): Boolean {
        backup.deleteRecursively()
        if (target.exists() && !target.renameTo(backup)) return false
        if (!staging.renameTo(target)) {
            if (backup.exists()) backup.renameTo(target)
            return false
        }
        return true
    }

    private fun restore(target: File, backup: File) {
        target.deleteRecursively()
        if (backup.exists()) backup.renameTo(target)
    }

    private fun writeMeta(root: File, manifest: HotwordPackManifest, installedAt: Long): File? {
        val meta = File(root, manifest.id + HotwordPackFormats.RECEIPT_SUFFIX)
        val text = buildString {
            append("version=").append(manifest.version).append('\n')
            append("wordCount=").append(manifest.wordCount).append('\n')
            append("installedAt=").append(installedAt).append('\n')
        }
        return runCatching {
            meta.writeText(text, Charsets.UTF_8)
            meta
        }.getOrNull()
    }
}
