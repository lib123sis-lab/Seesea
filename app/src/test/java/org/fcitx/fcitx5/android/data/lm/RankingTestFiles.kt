/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import java.io.Closeable
import java.io.File
import java.nio.file.Files

// Keep the block out of the cleanup frame so the JVM can reclaim its mapped buffers.
internal fun withRankingTestDirectory(prefix: String, block: (File) -> Unit) {
    val dir = Files.createTempDirectory(prefix).toFile()
    // Preserve the assertion failure if cleanup also fails.
    Closeable { deleteRankingTestDirectory(dir) }.use { block(dir) }
}

private fun deleteRankingTestDirectory(dir: File) {
    if (dir.deleteRecursively()) return
    // Windows can hold a closed file until the last mapped buffer has been cleaned.
    if (File.separatorChar == '\\') {
        System.gc()
        repeat(20) {
            Thread.sleep(25)
            if (dir.deleteRecursively()) return
        }
    }
    error("Could not remove ranking test directory: $dir")
}
