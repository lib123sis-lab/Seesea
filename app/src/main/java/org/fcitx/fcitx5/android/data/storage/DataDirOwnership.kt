/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.storage

import android.os.Process
import android.system.ErrnoException
import android.system.Os
import java.io.File
import timber.log.Timber

/**
 * Makes files that were staged in `cacheDir` look like ordinary app data.
 *
 * Android's `StorageStatsManager` groups files by their **group id**: everything whose gid is the
 * app's cache group (`u0_xxxxx_cache`) is reported as "cache", everything with the app's data group
 * is reported as "data". Downloaders stage large model archives in `cacheDir` and then `renameTo`
 * their final place inside `filesDir`; rename keeps the inode (and therefore the gid), so a 70 MB
 * voice model ended up counted as 70 MB of *cache* that the system could not clear and the user
 * could not account for (issue: "清空输入法缓存，退出再进缓存还是那么多").
 *
 * Re-assigning ownership to the app's own uid/gid (both are the data group) moves those files back
 * into the "data" bucket. Best effort: a failure only means the old, misleading statistics remain.
 */
object DataDirOwnership {

    private const val TAG = "DataDirOwnership"

    /** Adopts [root] and everything below it; safe to call with a missing path. */
    fun adopt(root: File) {
        if (!root.exists()) return
        val uid = Process.myUid()
        walk(root) { file ->
            try {
                Os.chown(file.absolutePath, uid, uid)
            } catch (e: ErrnoException) {
                Timber.tag(TAG).w(e, "cannot adopt %s", file.absolutePath)
            }
        }
    }

    /** Adopts several roots at once. */
    fun adoptAll(roots: Iterable<File>) = roots.forEach(::adopt)

    private fun walk(root: File, action: (File) -> Unit) {
        action(root)
        val children = root.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) walk(child, action) else action(child)
        }
    }
}
