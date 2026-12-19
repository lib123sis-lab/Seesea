// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.update.AndroidRelease
import kotlinx.coroutines.sync.withLock
import org.fcitx.fcitx5.android.data.update.ApkTransfer

internal class UpdatePreference(private val host: Fragment) : Preference(host.requireContext()) {
    private var task: Job? = null
    private var pending: AndroidRelease.Update? = null
    private var ready: File? = null

    init {
        isPersistent = false
        isIconSpaceReserved = false
        reset(null)
    }

    override fun onClick() {
        task?.takeIf { it.isActive }?.let {
            it.cancel()
            reset(null)
            return
        }
        val file = ready
        if (file != null && file.isFile) {
            install(file)
            return
        }
        val update = pending
        task = host.viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                if (update == null) checkLatest() else download(update)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                reset(context.getString(if (update == null) R.string.update_offline else R.string.update_failed))
            }
        }
        task?.start()
    }

    private fun reset(message: String?) {
        pending = null
        ready = null
        setTitle(R.string.update_check)
        val current = context.getString(R.string.current_version) + " " + AndroidRelease.installedLabel
        summary = if (message == null) current else "$current · $message"
    }

    private suspend fun checkLatest() {
        setTitle(R.string.update_checking)
        setSummary(R.string.update_cancel)
        val update = withContext(Dispatchers.IO) { AndroidRelease.latest() }
        if (!update.newerThan(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)) {
            reset(context.getString(R.string.update_current))
        } else if ("arm64-v8a" !in Build.SUPPORTED_ABIS) {
            reset(context.getString(R.string.update_abi, update.label))
        } else {
            pending = update
            title = context.getString(R.string.update_download, update.label, Formatter.formatFileSize(context, update.asset.size))
            summary = context.getString(R.string.update_notes) + "\n" +
                update.notes.ifBlank { context.getString(R.string.update_no_notes) } +
                "\n\n" + context.getString(R.string.update_mirror)
        }
    }

    private suspend fun download(update: AndroidRelease.Update) {
        setTitle(R.string.update_downloading)
        setSummary(R.string.update_cancel)
        val scope = host.viewLifecycleOwner.lifecycleScope
        val owner = task
        val dir = File(context.cacheDir, "updates")
        val target = File(dir, update.asset.sha256 + ".apk")
        withContext(Dispatchers.IO) {
            ApkTransfer.lock.withLock {
                dir.mkdirs()
                val stale = System.currentTimeMillis() - 86_400_000L
                dir.listFiles()?.forEach {
                    if ((it.extension == "apk" && it != target) ||
                        (it.extension in setOf("part", "resume") && it.lastModified() < stale)) it.delete()
                }
                if (target.isFile && target.length() == update.asset.size &&
                    runCatching { AndroidRelease.verify(context, target, update) }.isSuccess) return@withLock
                target.delete()
                val temp = File(dir, update.asset.sha256 + ".part")
                require(dir.usableSpace + temp.length() > update.asset.size)
                try {
                    ApkTransfer.fetch(update.asset, temp) { index, percent ->
                        scope.launch {
                            if (task === owner && owner?.isActive == true) {
                                title = if (index < 0) context.getString(R.string.parallel_progress, -index, percent)
                                    else context.getString(R.string.update_progress, index + 1, percent)
                            }
                        }
                    }
                    ensureActive()
                    AndroidRelease.verify(context, temp, update)
                    ensureActive()
                    require(temp.renameTo(target))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    temp.delete()
                    File(temp.path + ".resume").delete()
                    throw e
                }
            }
        }
        ready = target
        title = context.getString(R.string.update_install, update.label)
        summary = null
    }

    private fun install(file: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                setSummary(R.string.update_permission)
                host.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
                return
            }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".clipboard-sync.images", file)
            host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            summary = null
        } catch (_: RuntimeException) {
            setSummary(R.string.update_install_failed)
        }
    }
}
