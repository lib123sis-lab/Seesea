// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning

import android.content.Context
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.io.File

/** Fixed internal path; caller must stop native engine before invalidating for a restore. */
internal object NativeLearningStorage {
    fun directory(context: Context): File {
        val root=context.noBackupFilesDir.canonicalFile
        val directory=File(root,"c2-native")
        check(directory.isDirectory || directory.mkdir())
        check(directory.canonicalFile==directory.absoluteFile)
        val info=Os.lstat(directory.path)
        check(OsConstants.S_ISDIR(info.st_mode) && info.st_uid==Process.myUid())
        Os.chmod(directory.path,448) // 0700
        return directory
    }
    fun invalidateAfterNativeStop(context: Context) {
        val directory=directory(context)
        val marker=File(directory,"c2-native-invalidated")
        val file=Os.open(marker.path,OsConstants.O_CREAT or OsConstants.O_WRONLY or OsConstants.O_NOFOLLOW,384)
        try {
            val info=Os.fstat(file)
            check(OsConstants.S_ISREG(info.st_mode) && info.st_uid==Process.myUid() && info.st_nlink==1L &&
                info.st_size==0L && info.st_mode and 63==0)
            Os.fsync(file)
        } finally {Os.close(file)}
        val fd=Os.open(directory.path,OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW,0)
        try {check(OsConstants.S_ISDIR(Os.fstat(fd).st_mode));Os.fsync(fd)} finally {Os.close(fd)}
    }
}
