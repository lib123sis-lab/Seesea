// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import android.content.Context
import androidx.preference.PreferenceManager
import java.io.File

/** Runs on the storage worker. Retry any still-present files on the next launch. */
internal object RetiredDiagnostics {
    private val keys = listOf("last_crash_time", "local_crash_recording_enabled",
        "local_crash_retention_hours", "local_diagnostics_last_exit_timestamp")

    fun clear(context: Context) {
        clearStore(context)
        if (android.os.Build.VERSION.SDK_INT >= 24 && !context.isDeviceProtectedStorage) {
            clearStore(context.createDeviceProtectedStorageContext())
        }
    }

    private fun clearStore(ctx: Context) {
        removeFiles(ctx.noBackupFilesDir, ctx.filesDir, ctx.cacheDir)
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        if (keys.any(prefs::contains)) {
            val editor = prefs.edit()
            keys.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    internal fun removeFiles(noBackup: File, files: File, cache: File) {
        fun purge(root: File, path: String, pattern: String) {
            val dir = File(root, path)
            if (!dir.isDirectory || dir.canonicalFile != File(root.canonicalFile, path)) return
            val names = Regex(pattern)
            dir.listFiles()?.forEach { file ->
                if (file.isFile && names.matches(file.name)) file.delete()
            }
            dir.delete() // Empty directories only.
        }
        purge(noBackup, "local-crash-records", "crash-record-[0-9]+[.]txt")
        purge(files, "diagnostics/stall", "stall-[0-9]{8}-[0-9]{6}[.]txt")
        purge(files, "diagnostics", "crash-[0-9]{8}-[0-9]{6}-[0-9]{3}(-[0-9]+)?[.]txt")
        purge(cache, "diagnostics", "penguin-diagnostics-[0-9]{8}-[0-9]{6}[.]zip")
    }
}
