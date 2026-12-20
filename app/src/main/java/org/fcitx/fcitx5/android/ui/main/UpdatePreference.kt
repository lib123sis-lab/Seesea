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
import org.fcitx.fcitx5.android.data.update.UpdateService
import org.fcitx.fcitx5.android.data.update.UpdatePlan
import org.fcitx.fcitx5.android.data.update.UpdateChecks
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder

internal class UpdatePreference(private val host: Fragment) : Preference(host.requireContext()) {
    private var task: Job? = null
    private var dialog: androidx.appcompat.app.AlertDialog? = null
    private var ready: File? = null

    init {
        isPersistent = false
        isIconSpaceReserved = false
        reset(null)
    }

    private var observer: Job? = null

    override fun onAttached() {
        super.onAttached()
        observer = host.lifecycleScope.launch {
            UpdateService.status.collect { state ->
                if (state == null) return@collect
                ready = state.ready
                if (!state.running && state.ready == null) reset(state.message)
                else {
                    title = state.message
                    summary = if (state.running) context.getString(R.string.update_cancel) else null
                }
            }
        }
    }

    override fun onDetached() {
        dialog?.dismiss()
        dialog = null
        task?.cancel()
        observer?.cancel()
        super.onDetached()
    }

    override fun onClick() {
        if (UpdateService.status.value?.running == true) {
            UpdateService.pause(context)
            reset(null)
            return
        }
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
        task = host.viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                checkLatest()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                reset(context.getString(R.string.update_offline))
            }
        }
        task?.start()
    }

    private fun reset(message: String?) {
        ready = null
        setTitle(R.string.update_check)
        val current = context.getString(R.string.current_version) + " " + AndroidRelease.installedLabel
        summary = if (message == null) current else "$current · $message"
    }

    private suspend fun checkLatest() {
        setTitle(R.string.update_checking)
        setSummary(R.string.update_cancel)
        val update = withContext(Dispatchers.IO) { AndroidRelease.latest() }
        val newer = update.newerThan(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        UpdateChecks.record(context, newer)
        if (!newer) {
            reset(context.getString(R.string.update_current))
        } else if ("arm64-v8a" !in Build.SUPPORTED_ABIS) {
            reset(context.getString(R.string.update_abi, update.label))
        } else {
            val delta = withContext(Dispatchers.IO) {
                val source = File(context.applicationInfo.sourceDir)
                val options = UpdatePlan.lookup(update.asset)?.deltas.orEmpty().filter { it.baseSize == source.length() }
                if (options.isEmpty()) null else {
                    val hash = UpdatePlan.fileHash(source)
                    options.firstOrNull { it.base == hash }
                }
            }
            reset(null)
            val message = (if (delta != null) context.getString(R.string.update_delta,
                Formatter.formatFileSize(context, update.asset.size)) + "\n" else "") +
                context.getString(R.string.update_notes) + "\n" +
                UpdateChecks.brief(update.notes)
                    .ifBlank { context.getString(R.string.update_no_notes) } +
                "\n\n" + context.getString(R.string.update_mirror)
            dialog = glassDialogBuilder(context)
                .setTitle(context.getString(R.string.update_download, update.label,
                    Formatter.formatFileSize(context, delta?.size ?: update.asset.size)))
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.confirm_update) { _, _ ->
                    try {
                        UpdateService.start(context, update)
                    } catch (_: RuntimeException) {
                        reset(context.getString(R.string.update_failed))
                    }
                }.show()
        }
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
