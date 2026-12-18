/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice
import java.io.File

/** Callers serialize this with recognizer creation and run on an IO dispatcher. */
internal object SherpaPromotion {
    private fun backupOf(target: File) = File(target.parentFile, target.name + ".backup")

    /** Return false without deleting either copy when recovery is ambiguous. */
    fun recover(target: File, isValid: (File) -> Boolean): Boolean {
        val backup = backupOf(target)
        if (!backup.exists()) return true
        if (!target.exists()) return backup.renameTo(target)
        if (!isValid(target)) {
            val rejected = File(target.parentFile, target.name + ".rejected")
            if (rejected.exists() || !target.renameTo(rejected)) return false
            if (!backup.renameTo(target)) {
                rejected.renameTo(target)
                return false
            }
            return true
        }
        return backup.deleteRecursively()
    }

    fun promote(target: File, staged: File, isValid: (File) -> Boolean): Boolean {
        val backup = backupOf(target)
        if (backup.exists() || !isValid(staged)) return false
        val hadOld = target.exists()
        if (hadOld && !target.renameTo(backup)) return false
        if (!staged.renameTo(target)) {
            if (hadOld) backup.renameTo(target)
            return false
        }
        if (!isValid(target)) {
            // Leave both copies intact for explicit recovery if either move fails.
            if (target.renameTo(staged) && hadOld) backup.renameTo(target)
            return false
        }
        if (hadOld && !backup.deleteRecursively()) return false
        return true
    }
}
