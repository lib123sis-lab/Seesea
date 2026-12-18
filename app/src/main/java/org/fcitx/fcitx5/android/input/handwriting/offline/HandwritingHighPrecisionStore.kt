// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import android.content.Context
import java.io.File

/**
 * H7 first-version external "high precision" handwriting pack.
 *
 * The pack is deliberately outside the APK and mirrors the verified catalogue used by
 * [HandwritingModelStore] (same release archive, sha256-checked per file). It installs to
 * files/handwriting-hi/ and takes precedence over bundled assets once complete, so a future
 * build can replace the catalogue with a larger PP-OCRv5 model without changing this class.
 */
internal object HandwritingHighPrecisionStore {
    const val DIRECTORY = "handwriting-hi"

    fun dir(context: Context): File = File(context.filesDir, DIRECTORY)

    fun file(context: Context, name: String): File = File(dir(context), name)

    fun installed(context: Context): Boolean = runCatching {
        HandwritingPackFiles.complete(dir(context), HandwritingModelStore.specs(context))
    }.getOrDefault(false)

    fun installedBytes(context: Context): Long = runCatching {
        HandwritingPackFiles.bytes(dir(context), HandwritingModelStore.specs(context))
    }.getOrDefault(0L)

    fun archiveBytes(context: Context): Long = HandwritingModelStore.archiveBytes(context)

    fun download(context: Context, progress: (Long, Long) -> Unit) =
        HandwritingModelStore.downloadInto(context, dir(context), progress)

    fun delete(context: Context): Boolean = dir(context).deleteRecursively()
}
