/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import java.io.File
import java.util.concurrent.CancellationException

/** Serialized by SherpaVoiceModels. Never remove or replace a failed installation. */
internal object BundledVoiceMigration {
    fun <T> open(
        directory: File,
        names: List<String>,
        verified: () -> Boolean,
        fromApk: () -> T,
        fromDisk: () -> T,
    ): T {
        val model = try {
            fromApk()
        } catch (failure: Throwable) {
            // Some JNI builds lack the asset entry point but support loading by absolute path.
            if (failure is CancellationException ||
                (failure !is Exception && failure !is UnsatisfiedLinkError)
            ) throw failure
            if (!verified()) throw failure
            return fromDisk()
        }
        // Only the old extractor's exact files qualify. Leave backups, custom files and
        // incomplete sets alone. An inability to reclaim space must not lose a live model.
        try {
            if (directory.isDirectory && directory.canonicalFile == directory.absoluteFile && verified()) {
                names.forEach { File(directory, it).delete() }
                directory.delete() // succeeds only when empty
            }
        } catch (_: java.io.IOException) {
            // Keep the extraction if the filesystem cannot resolve its real path.
        } catch (_: SecurityException) {
            // Non-fatal: the bundled model is already usable.
        }
        return model
    }
}
