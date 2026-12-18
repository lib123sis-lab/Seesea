/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.Charset

/**
 * Best-effort atomic text file writes.
 *
 * Data files written by the IME (hidden words, rejection memory, sync journals) used to be written
 * with [File.writeText], which can leave a half-written file behind when the process is killed
 * mid-write. This helper writes to `<name>.tmp`, fsyncs it, then renames over the target. Reads can
 * optionally fall back to `<name>.bak` when the main file is missing or unreadable.
 *
 * This is intentionally small and allocation-light: it is called from the input path.
 */
object AtomicFiles {
    private const val TAG = "AtomicFiles"
    private const val TempSuffix = ".tmp"
    private const val BackupSuffix = ".bak"
    private const val MaxBackupBytes = 4L * 1024L * 1024L

    /** Writes [text] as UTF-8, replacing [target] atomically. Returns false on I/O failure. */
    fun writeText(target: File, text: String, charset: Charset = Charsets.UTF_8): Boolean =
        writeBytes(target, text.toByteArray(charset))

    /** Writes [bytes] to [target] atomically. Returns false on I/O failure. */
    fun writeBytes(target: File, bytes: ByteArray, keepBackup: Boolean = true): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        val temp = File(parent, target.name + TempSuffix)
        return try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                // Some file systems refuse rename-over-existing; retry once after deleting.
                target.delete()
                if (!temp.renameTo(target)) {
                    temp.delete()
                    return false
                }
            }
            if (keepBackup && bytes.size <= MaxBackupBytes) {
                runCatching { File(parent, target.name + BackupSuffix).delete() }
            }
            true
        } catch (failure: IOException) {
            Log.w(TAG, "Could not write ${target.name}", failure)
            temp.delete()
            false
        }
    }

    /** Reads [target] as UTF-8; returns null when missing or empty. */
    fun readText(target: File): String? = readBytes(target)?.toString(Charsets.UTF_8)

    /**
     * Reads [target], falling back to `<name>.bak` when the primary file is missing or unreadable.
     * A file that exists but is empty is treated as valid (empty list) and does not trigger fallback.
     */
    fun readBytes(target: File): ByteArray? {
        val direct = runCatching { target.readBytes() }.getOrNull()
        if (direct != null) return direct
        val backup = File(target.parentFile, target.name + BackupSuffix)
        return runCatching { backup.readBytes() }.getOrNull()
    }

    /** Removes [target] and its transient files. */
    fun delete(target: File) {
        runCatching { target.delete() }
        runCatching { File(target.parentFile, target.name + TempSuffix).delete() }
    }
}
