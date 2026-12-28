// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import java.io.File

/** Personal file restoration only. Clipboard rows have a separate Room merge transaction. */
object AndroidPersonalFileRestore {
    class PausedFailure : Exception("恢复校验未完成，输入引擎已暂停保护个人词库；请重新打开应用，勿清除数据。")
    class PauseFailure : Exception("输入引擎暂停未完成，未写入个人文件，请重新打开应用。")
    class RestartFailure(val committed: Boolean) : Exception("输入引擎尚未重新启动")

    private fun selected(backup: InspectedBackup): List<BackupEntry> = backup.manifest.entries.filter {
        it.root == BackupRoot.PINYIN_USER || it.root == BackupRoot.USER_DICTIONARIES || it.root == BackupRoot.ENGLISH_USER
    }

    fun eligibility(backup: InspectedBackup, runtime: String): Boolean = runCatching {
        val entries = selected(backup)
        require(entries.isNotEmpty() && entries.size <= BackupRestoreJournal.MAX_ROWS)
        for (entry in entries) BackupRestoreJournal.validatePath(entry.root.id, entry.path)
        if (entries.any { it.root != BackupRoot.ENGLISH_USER && (it.root != BackupRoot.PINYIN_USER || it.path != "customphrase") })
            NativeBackupFingerprint.requireCompatible(backup.manifest.metadata.nativeRuntimeSha256, runtime)
    }.isSuccess

    fun hasNativeSettings(backup: InspectedBackup) = NativePreferenceFiles.available(backup)

    suspend fun restore(context: Context, prepared: BackupImportPreparation.Prepared,
                        includeUserFiles: Boolean = true,
                        includeNativeSettings: Boolean = false): PersonalFileRestore.Result =
        withContext(NonCancellable + Dispatchers.IO) {
            val backup = prepared.reinspect()
            val runtime = if (includeUserFiles) NativeBackupFingerprint.compute(File(context.applicationInfo.nativeLibraryDir)) else ""
            require(!includeUserFiles || eligibility(backup, runtime)) { "备份原生兼容标识或个人文件路径不支持恢复，原有数据未修改" }
            require(includeUserFiles || includeNativeSettings && hasNativeSettings(backup))
            org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision.APP.beginChange().use {
            val pending = PersonalRestoreWriteGate.APP.reserveRestore()
            var filesLease: PersonalRestoreWriteGate.Lease? = null
            var nativeLease: NativeRestorePause.Lease? = null
            var nativePauseAttempted = false
            var safeToResume = false
            var committed = false
            val staging = mutableListOf<File>()
            try {
                filesLease = pending.awaitQuiescent(30000)
                nativePauseAttempted = true
                nativeLease = FcitxDaemon.pauseNativeForRestore()
                val javaStop = requireNotNull(filesLease)
                val nativeStop = requireNotNull(nativeLease)
                val gate = BackupRestoreRollback.QuiescenceGate {
                    javaStop.requireHeld()
                    nativeStop.requireStopped()
                }
                val checked = prepared.reinspect()
                require(!includeUserFiles || eligibility(checked, runtime))
                val sources = (if (includeUserFiles) selected(checked) else emptyList()).map { entry ->
                    PersonalFileRestore.Source(entry.root.id, entry.path,
                        requireNotNull(checked.files["entries/${entry.root.id}/${entry.path}"]), entry.sha256)
                }
                val boot = FcitxApplication.getInstance().directBootAwareContext
                val incoming = File(context.cacheDir, "personal-file-restores")
                check(incoming.isDirectory || incoming.mkdirs())
                val sync = BackupRestoreJournal.DirectorySync { directory ->
                    val fd = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
                    try { Os.fsync(fd) } finally { Os.close(fd) }
                }
                gate.requireStopped()
                val live = requireNotNull(boot.getExternalFilesDir(null)).canonicalFile
                if (includeUserFiles) org.fcitx.fcitx5.android.data.learning.NativeLearningStorage.invalidateAfterNativeStop(boot)
                // Preparing text settings never changes live files. Resume on a staging failure.
                safeToResume = true
                val settings = if (includeNativeSettings) NativePreferenceFiles.stage(checked, live, incoming.canonicalFile, staging)
                    else emptyList()
                safeToResume = false
                val result = PersonalFileRestore.restore(sources + settings, live,
                    boot.noBackupFilesDir.canonicalFile, incoming.canonicalFile, sync, gate)
                safeToResume = true
                committed = true
                result
            } catch (failure: PersonalFileRestore.Failure) {
                safeToResume = failure.safeToResume
                if (!safeToResume) throw PausedFailure()
                throw failure
            } catch (failure: Exception) {
                if (nativeLease == null && nativePauseAttempted) throw PauseFailure()
                if (nativeLease != null && !safeToResume) throw PausedFailure()
                throw failure
            } finally {
                for (staged in staging) staged.delete()
                if (nativeLease == null || safeToResume) {
                    if (filesLease != null) filesLease.releaseAfterVerification()
                    else pending.cancelBeforeApply()
                    nativeLease?.let { lease ->
                        try { FcitxDaemon.resumeNativeAfterRestore(lease) }
                        catch (_: Exception) { throw RestartFailure(committed) }
                    }
                }
                // An unverified failure deliberately retains both pauses until a new process
                // re-runs the durable journal recovery; never restart on unchecked partial files.
            }
            }
        }
}
