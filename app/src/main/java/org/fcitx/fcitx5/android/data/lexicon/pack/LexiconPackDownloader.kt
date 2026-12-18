// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon.pack

import java.io.File

/**
 * Transport contract for remote lexicon packs. No network implementation lives in this module:
 * the UI supplies a downloader (or uses [LexiconPackImporter] for a locally picked file) and the
 * repository only ever observes the installed result.
 */
interface LexiconPackDownloader {

    data class Request(
        val url: String,
        /** Lower-case or upper-case hex; blank/null disables verification (not recommended). */
        val expectedSha256: String?,
        val packId: String,
        val version: Int
    )

    /**
     * Downloads [request] into a temporary file and returns the verified archive. Implementations
     * must honour [isCancelled] and delete partial output before returning/throwing.
     */
    suspend fun download(
        request: Request,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): File
}

class LexiconPackDownloadException(message: String, cause: Throwable? = null) : Exception(message, cause)
