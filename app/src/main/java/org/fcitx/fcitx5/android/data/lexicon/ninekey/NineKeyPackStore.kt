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

/** Why an installed pack directory is not usable. */
internal sealed class NineKeyPackStateProblem {
    data object NoReceipt : NineKeyPackStateProblem()
    data object NoManifest : NineKeyPackStateProblem()
    data object BadManifest : NineKeyPackStateProblem()
    data object ReceiptSizeMismatch : NineKeyPackStateProblem()
    data class Payload(val problem: NineKeyPackProblem) : NineKeyPackStateProblem()
}

/**
 * State of one pack directory. The keyboard startup path only ever asks
 * [NineKeyPackStore.activeInstalled], and only a [Installed] answer is allowed to redirect
 * loading away from the builtin assets; everything else falls back silently (with a Timber log
 * from the caller).
 */
internal sealed class NineKeyPackState {
    data object NotInstalled : NineKeyPackState()
    data class Installed(
        val manifest: NineKeyPackManifest,
        val receipt: NineKeyPackReceipt,
    ) : NineKeyPackState()

    data class Broken(val problem: NineKeyPackStateProblem) : NineKeyPackState()
}

/** One directory under the pack root, as shown by the settings page. */
internal data class NineKeyPackEntry(
    val id: String,
    val dir: File,
    val state: NineKeyPackState,
    val manifest: NineKeyPackManifest?,
    val receipt: NineKeyPackReceipt?,
) {
    val installed: Boolean get() = state is NineKeyPackState.Installed
}

/**
 * Filesystem-level state machine for external nine-key packs, plus the fallback decision.
 *
 * Everything here takes a plain [File] root and is JVM-testable; the Android `Context` glue
 * (external files dir, reload signal) lives in `NineKeyPackRuntime.kt`. A pack is usable only
 * when its `<id>.sha256` receipt exists, its recorded sizes match the files on disk, and
 * [NineKeyPackVerifier] accepts the headers. The digests themselves are *not* recomputed on
 * every start ([NineKeyPackVerifier.verify] with `checkHashes = false`); they were checked at
 * install time and the settings page can re-check them on demand.
 */
internal object NineKeyPackStore {

    /** `data/ninekey` under the app's external files dir. */
    fun packRoot(baseDir: File): File = File(baseDir, "data/ninekey")

    fun receiptFile(root: File, id: String): File =
        File(root, id + NineKeyPackFormats.RECEIPT_SUFFIX)

    /** All pack directories under [root], by id. Orphan `.old` / `.staging-*` entries are skipped. */
    fun entries(root: File): List<NineKeyPackEntry> {
        val children = root.listFiles() ?: return emptyList()
        return children
            .filter { it.isDirectory }
            .filter { !it.name.startsWith(".") && !it.name.endsWith(".old") }
            .filter { NineKeyPackFormats.ID_PATTERN.matches(it.name) }
            .sortedBy { it.name }
            .map { dir -> describe(root, dir) }
    }

    /** The pack the loader should prefer, or null to stay on the builtin assets. */
    fun activeInstalled(root: File): NineKeyPackEntry? = entries(root)
        .filterIsInstance<NineKeyPackEntry>()
        .filter { it.state is NineKeyPackState.Installed }
        .maxByOrNull {
            (it.state as NineKeyPackState.Installed).receipt.installedAtMs
        }

    /** The most recently modified (`installedAtMs` desc) pack, valid or not. */
    fun describe(root: File, id: String): NineKeyPackEntry? {
        val dir = File(root, id)
        if (!dir.isDirectory) return null
        return describe(root, dir)
    }

    fun describe(root: File, dir: File): NineKeyPackEntry {
        val id = dir.name
        val manifest = manifestOf(dir)
        val receipt = NineKeyPackReceipt.read(receiptFile(root, id))
        val state = decide(dir, manifest, receipt)
        return NineKeyPackEntry(id, dir, state, manifest, receipt)
    }

    /** State of a pack directory given its parsed manifest and receipt (pure). */
    fun decide(
        dir: File,
        manifest: NineKeyPackManifest?,
        receipt: NineKeyPackReceipt?,
    ): NineKeyPackState {
        if (receipt == null) {
            return NineKeyPackState.Broken(
                if (manifest == null) NineKeyPackStateProblem.NoManifest
                else NineKeyPackStateProblem.NoReceipt
            )
        }
        if (manifest == null) return NineKeyPackState.Broken(NineKeyPackStateProblem.NoManifest)
        if (receipt.id != manifest.id || receipt.bytes != manifest.bytes ||
            !receipt.t9aSha256.equals(manifest.t9aSha256, ignoreCase = true) ||
            !receipt.idxSha256.equals(manifest.idxSha256, ignoreCase = true)
        ) {
            return NineKeyPackState.Broken(NineKeyPackStateProblem.BadManifest)
        }
        val t9a = File(dir, NineKeyPackFormats.T9A_FILE)
        val idx = File(dir, NineKeyPackFormats.IDX_FILE)
        if (t9a.length() != receipt.t9aBytes || idx.length() != receipt.idxBytes) {
            return NineKeyPackState.Broken(NineKeyPackStateProblem.ReceiptSizeMismatch)
        }
        val problem = NineKeyPackVerifier.verify(dir, manifest, checkHashes = false)
        return if (problem == null) {
            NineKeyPackState.Installed(manifest, receipt)
        } else {
            NineKeyPackState.Broken(NineKeyPackStateProblem.Payload(problem))
        }
    }

    fun manifestOf(dir: File): NineKeyPackManifest? {
        val file = File(dir, NineKeyPackFormats.MANIFEST_FILE)
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return (NineKeyPackManifest.parse(text) as? NineKeyPackManifestResult.Parsed)?.manifest
    }

    /**
     * Remove one pack: its directory and its receipt. Returns true when something was removed.
     * The caller is responsible for re-loading the nine-key table afterwards
     * (`NineKeyPackRuntime.delete` does that).
     */
    fun delete(root: File, id: String): Boolean {
        if (!NineKeyPackFormats.ID_PATTERN.matches(id)) return false
        var removed = false
        val dir = File(root, id)
        if (dir.isDirectory) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            removed = dir.delete() || removed
        }
        val backup = File(root, id + ".old")
        if (backup.isDirectory) {
            backup.deleteRecursively()
            removed = true
        }
        val receipt = receiptFile(root, id)
        if (receipt.isFile) {
            removed = receipt.delete() || removed
        }
        return removed
    }
}
