// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

/** Android API 21+ directory durability barriers; host tests inject their own boundary. */
object AndroidDictionaryStore {
    private val directorySync = GamePackStore.DirectorySync { directory ->
        try {
            val fd = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
            try { Os.fsync(fd) } finally { Os.close(fd) }
        } catch (e: ErrnoException) {
            throw IOException("词库安装目录同步失败，已保留可恢复文件", e)
        }
    }
    fun games(directory: File) = GamePackStore(directory, directorySync)
    fun downloads(directory: File) = GamePackStore.downloaded(directory, directorySync)
}
