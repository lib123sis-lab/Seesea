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

package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.data.lexicon.ninekey.*

import android.content.Context
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import timber.log.Timber
import java.io.File

/**
 * Android glue between the pack store/installer and the nine-key loader.
 *
 * All entry points are `suspend`-free but do file IO on the caller's thread: the settings page
 * calls them inside `withContext(Dispatchers.IO)`, and the loader only reads the store from its
 * own worker. Nothing here touches `ContentResolver` — the page copies the SAF stream to a temp
 * file first, which keeps the whole install flow JVM-testable
 * ([NineKeyPackInstaller.install]).
 *
 * Root: `context.getExternalFilesDir(null)/data/ninekey` (falls back to `filesDir` when external
 * storage is unavailable, e.g. in a restricted profile).
 */
internal object NineKeyPackRuntime {

    fun root(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return NineKeyPackStore.packRoot(base)
    }

    /** Packs currently on disk, including broken ones (the page shows them as "needs remove"). */
    fun entries(context: Context): List<NineKeyPackEntry> = NineKeyPackStore.entries(root(context))

    /** The external dir the loader would use, or null when the builtin assets are in effect. */
    fun activeDir(context: Context): File? = NineKeyPackStore.activeInstalled(root(context))?.dir

    /**
     * Install [zip], replacing any pack with the same id.
     *
     * On success the in-memory nine-key snapshot is rebuilt ([NineKeyLexicon.reload]) so the
     * next key press reads the new table; on failure the previous pack stays untouched and the
     * snapshot is left alone.
     */
    fun install(context: Context, zip: File): NineKeyPackInstallResult {
        val result = NineKeyPackInstaller.install(root(context), zip)
        when (result) {
            is NineKeyPackInstallResult.Installed -> {
                Timber.i("Nine-key pack %s installed", result.id)
                NineKeyLexicon.reload(context)
            }

            is NineKeyPackInstallResult.ManifestRejected ->
                Timber.w("Nine-key pack rejected: %s", result.reason)

            is NineKeyPackInstallResult.PayloadRejected ->
                Timber.w("Nine-key pack payload rejected: %s", result.problem)

            is NineKeyPackInstallResult.ZipRejected ->
                Timber.w("Nine-key pack zip rejected: %s", result.reason)

            NineKeyPackInstallResult.IoFailed ->
                Timber.w("Nine-key pack install failed while writing to disk")
        }
        return result
    }

    /** Remove one pack; the loader falls back to the builtin assets and reloads. */
    fun delete(context: Context, id: String): Boolean {
        val removed = NineKeyPackStore.delete(root(context), id)
        if (removed) {
            Timber.i("Nine-key pack %s removed", id)
            NineKeyLexicon.reload(context)
        }
        return removed
    }

    /** Re-run the full sha256 verification for one pack (settings page "verify" action). */
    fun verify(context: Context, id: String): NineKeyPackProblem? {
        val entry = NineKeyPackStore.describe(root(context), id) ?: return null
        val manifest = entry.manifest ?: return NineKeyPackProblem.MISSING_T9A
        return NineKeyPackVerifier.verify(entry.dir, manifest, checkHashes = true)
    }
}
