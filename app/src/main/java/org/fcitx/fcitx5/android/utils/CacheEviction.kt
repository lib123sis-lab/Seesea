// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import java.io.File

/** Background pressure cleanup must not pull a staged model or transfer out from under its owner. */
internal object CacheEviction {
    private const val GRACE_MS = 24 * 60 * 60 * 1000L
    private val staging = listOf("voice-pack-download-", "voice-model-download-", "handwriting-models.",
        "clipboard-sync-staging", "send-", "seesea-win-", "modular-", "updates", "personal-file-restores",
        "dict-", "dictionary-", "all-dictionary-downloads", "cropped", "diagnostics")

    fun free(root: File, target: Long, protectStaging: Boolean, now: Long = System.currentTimeMillis()): Long {
        if (target <= 0L || !root.isDirectory) return 0L
        val base = root.canonicalFile
        fun protected(file: File): Boolean {
            if (!protectStaging) return false
            val top = file.relativeTo(base).path.substringBefore(File.separatorChar)
            return staging.any { top.startsWith(it) } &&
                maxOf(file.lastModified(), File(base, top).lastModified()) >= now - GRACE_MS
        }
        val files = base.walkTopDown()
            .onEnter { it == base || (it.canonicalFile == it && !protected(it)) }
            .filter { it.isFile && !protected(it) }
            .sortedBy { it.lastModified() }
        var freed = 0L
        for (file in files) {
            if (freed >= target) break
            if (file.canonicalFile != file || protected(file)) continue
            val size = file.length()
            if (file.delete()) freed += size
        }
        // Directory lifetime belongs to the downloader/importer, even while it is empty.
        return freed
    }
}
