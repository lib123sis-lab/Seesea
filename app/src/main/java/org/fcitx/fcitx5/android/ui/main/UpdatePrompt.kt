// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.SharedPreferences
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.update.UpdateChecks
import org.fcitx.fcitx5.android.data.update.UpdatePlan
import org.fcitx.fcitx5.android.data.update.UpdateService
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder

/** Only the settings activity presents release notes. A background job never opens a window. */
internal class UpdatePrompt(private val host: MainActivity) : DefaultLifecycleObserver,
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val prefs = UpdateChecks.prefs(host)
    private var dialog: AlertDialog? = null
    private var showing: String? = null
    private var estimate: Job? = null
    private var waiting: Job? = null
    private var resumed = false

    override fun onResume(owner: LifecycleOwner) {
        resumed = true
        prefs.registerOnSharedPreferenceChangeListener(this)
        refresh()
    }

    override fun onPause(owner: LifecycleOwner) {
        resumed = false
        waiting?.cancel()
        waiting = null
        prefs.unregisterOnSharedPreferenceChangeListener(this)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        close()
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences, key: String?) {
        if (key == null || key == UpdateChecks.PENDING) refresh()
    }

    private fun close() {
        estimate?.cancel()
        dialog?.dismiss()
        dialog = null
        showing = null
    }

    private fun acknowledge(payload: String) {
        if (prefs.getString(UpdateChecks.PENDING, null) == payload)
            prefs.edit().remove(UpdateChecks.PENDING).apply()
    }

    private fun refresh() {
        if (!resumed || host.isFinishing || host.isDestroyed) return
        val payload = prefs.getString(UpdateChecks.PENDING, null)
        if (showing == payload) return
        close()
        if (payload == null) return
        val update = UpdateChecks.pending(payload, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        if (update == null) {
            acknowledge(payload)
            return
        }
        if (UpdateService.status.value?.running == true) {
            if (waiting?.isActive != true) waiting = host.lifecycleScope.launch {
                UpdateService.status.first { it?.running != true }
                refresh()
            }
            return
        }
        val supported = "arm64-v8a" in Build.SUPPORTED_ABIS
        val notes = UpdateChecks.brief(update.notes).ifBlank { host.getString(R.string.update_no_notes) }
        fun size(bytes: Long) = Formatter.formatFileSize(host, bytes)
        fun title(bytes: Long) = host.getString(R.string.update_download, update.label, size(bytes))
        val message = host.getString(R.string.update_notes) + "\n" + notes + "\n\n" +
            if (supported) host.getString(R.string.update_mirror) else host.getString(R.string.update_abi, update.label)
        val builder = glassDialogBuilder(host)
            .setTitle(if (supported) title(update.asset.size) else update.label)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel) { _, _ -> acknowledge(payload) }
            .setOnCancelListener { acknowledge(payload) }
        if (supported) builder.setPositiveButton(R.string.confirm_update) { _, _ ->
            acknowledge(payload)
            try {
                host.showUpdateProgress()
                UpdateService.start(host, update)
            } catch (_: RuntimeException) {
                Toast.makeText(host, R.string.update_failed, Toast.LENGTH_LONG).show()
            }
        }
        showing = payload
        val shown = builder.show()
        dialog = shown
        if (!supported) return
        // Checking the installed APK hash can take seconds. Never block the summary or Update button.
        estimate = host.lifecycleScope.launch {
            val source = File(host.applicationInfo.sourceDir)
            val delta = withContext(Dispatchers.IO) {
                try {
                    val options = UpdatePlan.lookup(update.asset)?.deltas.orEmpty().filter { it.baseSize == source.length() }
                    if (options.isEmpty()) null else {
                        val hash = UpdatePlan.fileHash(source)
                        options.firstOrNull { it.base == hash }
                    }
                } catch (_: java.io.IOException) {
                    null
                }
            }
            if (delta != null && shown === dialog && shown.isShowing) {
                shown.setTitle(title(delta.size))
                shown.setMessage(message + "\n" + host.getString(R.string.update_delta, size(update.asset.size)))
            }
        }
    }
}
