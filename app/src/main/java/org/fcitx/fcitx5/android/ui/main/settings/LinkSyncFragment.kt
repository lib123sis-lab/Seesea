// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.data.localsend.TransferRate
import org.fcitx.fcitx5.android.data.localsend.label
import android.app.ProgressDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.Toast
import androidx.preference.PreferenceViewHolder
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.provider.OpenableColumns
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.localsend.DeviceNameRules
import org.fcitx.fcitx5.android.data.localsend.WindowsRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import org.fcitx.fcitx5.android.data.localsend.LocalSendProtocol
import org.fcitx.fcitx5.android.data.localsend.LocalSendSender
import org.fcitx.fcitx5.android.data.localsend.NearbyReceiverService
import org.fcitx.fcitx5.android.data.localsend.LocalSendService
import org.fcitx.fcitx5.android.data.localsend.LocalSendSettings
import org.fcitx.fcitx5.android.data.localsend.LocalSendTransferLog
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder
import org.fcitx.fcitx5.android.design.DesignTokens
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground approval dialog takes precedence over the background request notification. */
open class LinkSyncFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    private data class Rows(
        val selfName: Preference,
        val status: Preference,
        val devices: PreferenceCategory,
        val saveHistory: Preference,
        val history: TransferHistoryPreference
    )

    private var rows: Rows? = null
    private var pendingPeer: LocalSendProtocol.Device? = null
    private var shownDevices: List<String> = emptyList()
    private var requestedNotifications = false
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && isResumed) NearbyReceiverService.begin(requireContext())
    }
    private val handler = Handler(Looper.getMainLooper())

    private var approval: TransferApproval? = null
    private val selected = linkedSetOf<Uri>()
    private var selectedType = 0
    private var reopenComposer = false
    private var composer: androidx.appcompat.app.AlertDialog? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (pendingPeer == null) return@registerForActivityResult
        selected.addAll(uris.orEmpty())
        if (isResumed) pendingPeer?.let(::compose) else reopenComposer = true
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!isAdded || !LocalSendSettings.allowed(requireContext())) return
            // enter() owns continuous discovery. Only reconnect after startup failed.
            if (!LocalSendSettings.isEnabled(requireContext())) connect()
            refresh()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun text(id: Int, vararg args: Any): String = requireContext().getString(id, *args)

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rows = null
        shownDevices = emptyList()
        val ctx = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx)

        preferenceScreen.addPreference(ResourceModelPreferences.toggle(ctx, text(R.string.nearby_master)).apply {
            key = "nearby_master"
            isChecked = LocalSendSettings.allowed(ctx)
            summaryOff = text(R.string.nearby_master_off)
            setOnPreferenceChangeListener { _, value ->
                val enabled = value == true
                LocalSendSettings.setAllowed(ctx, enabled)
                if (enabled) {
                    resumeNearby()
                } else {
                    handler.removeCallbacks(ticker)
                    approval?.close()
                    approval = null
                    composer?.dismiss()
                    pendingPeer = null
                    reopenComposer = false
                    selected.clear()
                    refresh(force = true)
                }
                true
            }
        })

        preferenceScreen.addPreference(object : Preference(ctx) {
            override fun onBindViewHolder(holder: PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                holder.itemView.setOnLongClickListener {
                    copyWindowsLink(R.string.nearby_windows_copied)
                    true
                }
            }
        }.apply {
            key = "nearby_windows"
            isIconSpaceReserved = false
            title = text(R.string.nearby_windows_releases)
            summary = text(R.string.nearby_windows_hint)
            setOnPreferenceClickListener {
                downloadWindows()
                true
            }
        })

        val selfName = Preference(ctx).apply {
            key = "link_sync_self_name"
            isIconSpaceReserved = false
            setOnPreferenceClickListener { editSelfName(); true }
        }
        preferenceScreen.addPreference(selfName)
        val devices = ResourceModelPreferences.category(ctx, text(R.string.nearby_choose))
        preferenceScreen.addPreference(devices)
        val status = ResourceModelPreferences.status(ctx, text(R.string.nearby_hint))
        preferenceScreen.addPreference(status)
        val history = TransferHistoryPreference(ctx).apply { isVisible = false }
        val saveHistory = ResourceModelPreferences.toggle(ctx, text(R.string.i18n_link_transfer_recent)).apply {
            isVisible = false
            widgetLayoutResource = R.layout.hy_history_switch
            isChecked = LocalSendSettings.savesHistory(ctx)
            setOnPreferenceChangeListener { _, value ->
                LocalSendSettings.saveHistory(ctx, value == true)
                refreshHistory(history, true)
                true
            }
        }
        preferenceScreen.addPreference(saveHistory)
        preferenceScreen.addPreference(history)
        rows = Rows(selfName, status, devices, saveHistory, history)
        val allowed = LocalSendSettings.allowed(ctx)
        selfName.isVisible = allowed
        devices.isVisible = allowed
        status.isVisible = false
    }

    private var savingWindows: CompletableDeferred<Uri?>? = null
    private val saveWindows = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { savingWindows?.complete(it) }

    private fun downloadWindows() {
        if (savingWindows != null) return
        val ctx = requireContext()
        val destination = CompletableDeferred<Uri?>()
        savingWindows = destination
        val progress = ProgressDialog(ctx).apply {
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            setTitle(R.string.nearby_windows_releases)
            setMessage(text(R.string.nearby_windows_progress, 1, WindowsRelease.sourceCount))
            max = 100
            setCanceledOnTouchOutside(false)
        }
        val job = viewLifecycleOwner.lifecycleScope.launch {
            var stage: File? = null
            try {
                progress.show()
                val release = withContext(Dispatchers.IO) {
                    val temp = File.createTempFile("seesea-win-", ".part", ctx.cacheDir)
                    stage = temp
                    WindowsRelease.fetch(temp) { line, percent ->
                        handler.post {
                            if (progress.isShowing) {
                                progress.setMessage(ctx.getString(R.string.nearby_windows_progress, line + 1, WindowsRelease.sourceCount))
                                progress.progress = percent
                            }
                        }
                    }
                }
                progress.dismiss()
                saveWindows.launch(release.name)
                val uri = destination.await() ?: return@launch
                withContext(Dispatchers.IO) {
                    val stream = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException()
                    stream.use { output ->
                        checkNotNull(stage).inputStream().use { input ->
                            if (input.copyTo(output, 65536) != release.size) throw java.io.IOException()
                        }
                    }
                }
                toast(text(R.string.nearby_windows_saved))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isResumed) glassDialogBuilder(ctx)
                    .setTitle(R.string.nearby_windows_error)
                    .setMessage(R.string.nearby_windows_retry)
                    .setPositiveButton(R.string.nearby_windows_source) { _, _ ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(WindowsRelease.PAGE))) }
                            .onFailure { copyWindowsLink(R.string.nearby_windows_fallback) }
                    }
                    .setNeutralButton(R.string.nearby_windows_copy) { _, _ ->
                        copyWindowsLink(R.string.nearby_windows_copied)
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
            } finally {
                progress.dismiss()
                stage?.delete()
                savingWindows = null
            }
        }
        progress.setOnCancelListener { job.cancel() }
    }

    private fun copyWindowsLink(message: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val link = try {
                withContext(Dispatchers.IO) { WindowsRelease.latest().urls.first() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WindowsRelease.PAGE
            }
            if (isResumed) copyResolvedLink(message, link)
        }
    }

    private fun copyResolvedLink(message: Int, link: String) {
        val copied = runCatching {
            val clipboard = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(text(R.string.nearby_windows_releases), link))
        }.isSuccess
        toast(text(if (copied) message else R.string.nearby_windows_copy_failed))
    }

    private var connecting: TransferApproval? = null
    private var peersJob: kotlinx.coroutines.Job? = null

    private fun connect() {
        val app = requireContext().applicationContext
        val gate = approval ?: return
        if (connecting === gate) return
        connecting = gate
        LocalSendService.startFor(app, this, gate::confirm) { started ->
            if (connecting === gate) connecting = null
            if (started && isResumed && approval === gate) refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        resumeNearby()
    }

    private fun resumeNearby() {
        if (!LocalSendSettings.allowed(requireContext())) {
            refresh(force = true)
            return
        }
        approval = TransferApproval(requireContext())
        if (Build.VERSION.SDK_INT >= 33 && !NearbyReceiverService.available(requireContext()) &&
            !requestedNotifications
        ) {
            requestedNotifications = true
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else NearbyReceiverService.begin(requireContext())
        connect()
        refresh(true)
        if (reopenComposer) pendingPeer?.let(::compose)
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, TICK_MS)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        approval?.close()
        approval = null
        peersJob?.cancel()
        LocalSendService.leaveIfStarted(this)
        super.onPause()
    }

    override fun onDestroyView() {
        historyLoad?.cancel()
        composer?.dismiss()
        composer = null
        rows = null
        super.onDestroyView()
    }

    private fun refresh(force: Boolean = false) {
        val row = rows ?: return
        if (!isAdded) return
        val app = requireContext().applicationContext
        val allowed = LocalSendSettings.allowed(app)
        row.selfName.isVisible = allowed
        row.devices.isVisible = allowed
        if (!allowed) row.status.isVisible = false
        if (!allowed) {
            peersJob?.cancel()
            historyLoad?.cancel()
            historyLoad = null
            row.history.isVisible = false
            row.saveHistory.isVisible = false
            row.history.render(null)
            row.devices.removeAll()
            shownDevices = emptyList()
            return
        }
        refreshHistory(row.history, force)
        val enabled = LocalSendSettings.isEnabled(app)
        if (force) {
            shownDevices = emptyList()
            // Clearing the rows too makes the caches below rebuild even when the fresh peer list is
            // empty (an empty list would otherwise match the just-reset cache and keep old rows).
            row.devices.removeAll()
        }
        // Activity context, not applicationContext: AppCompat per-app locales are applied to
        // the activity context, so the app context would format this row in the system language.
        row.selfName.title = LocalSendSettings.alias(app).ifBlank {
            text(if (resources.configuration.smallestScreenWidthDp >= 600) R.string.nearby_tablet else R.string.nearby_phone)
        }
        row.selfName.summary = if (enabled) text(R.string.nearby_visible, Build.MODEL) else text(R.string.nearby_unavailable)
        if (!enabled) {
            row.devices.removeAll()
            row.status.isVisible = true
            row.status.summary = null
            return
        }
        if (!force && peersJob?.isActive == true) return
        peersJob?.cancel()
        peersJob = viewLifecycleOwner.lifecycleScope.launch {
            val peers = withContext(Dispatchers.IO) {
                runCatching { LocalSendService.get(app).peers() }.getOrDefault(emptyList())
                    .filter { it.host.isNotBlank() && it.fingerprint.isNotBlank() }
                    .sortedBy { it.alias }
            }
            if (rows !== row || !LocalSendSettings.isEnabled(app)) return@launch
            row.status.summary = null
            row.status.isVisible = peers.isNotEmpty()
            refreshDevices(row.devices, peers, true)
        }
    }

    private fun refreshDevices(
        category: PreferenceCategory,
        peers: List<LocalSendProtocol.Device>,
        enabled: Boolean
    ) {
        val keys = peers.map { "${it.fingerprint}|${it.host}|${it.port}|${it.capabilities}|${it.alias}|${it.deviceModel}" }
        if (keys == shownDevices && category.preferenceCount > 0) {
            setChildrenEnabled(category, enabled)
            return
        }
        shownDevices = keys
        category.removeAll()
        if (peers.isEmpty()) {
            category.addPreference(
                ResourceModelPreferences.action(
                    requireContext(),
                    text(R.string.nearby_empty),
                    text(R.string.nearby_hint)
                ).apply { isSelectable = false }
            )
            setChildrenEnabled(category, enabled)
            return
        }
        peers.forEach { peer ->
            val title = peer.alias.ifBlank { peer.deviceModel.orEmpty().ifBlank { peer.host } }
            val item = ResourceModelPreferences.action(requireContext(), title, peer.deviceModel.orEmpty())
            item.setOnPreferenceClickListener {
                showPeerActions(peer)
                true
            }
            category.addPreference(item)
        }
        setChildrenEnabled(category, enabled)
    }

    private fun refreshHistory(category: TransferHistoryPreference, force: Boolean) {
        val revision = LocalSendTransferLog.revision
        if (!force && (loadedRevision == revision || historyLoad?.isActive == true)) return
        val ctx = requireContext()
        val app = ctx.applicationContext
        val owner = rows ?: return
        historyLoad?.cancel()
        historyLoad = lifecycleScope.launch {
            val enabled = LocalSendSettings.savesHistory(app)
            val entries = if (enabled) withContext(Dispatchers.IO) { LocalSendTransferLog.recent(app) } else emptyList()
            loadedRevision = revision
            if (rows !== owner || !LocalSendSettings.allowed(app)) return@launch
            owner.saveHistory.isVisible = true
            category.isVisible = enabled
            category.render(if (!enabled) null else { body ->
                if (entries.isEmpty()) {
                    body.addView(android.widget.TextView(ctx).apply {
                        setText(R.string.history_empty)
                        minHeight = resources.getDimensionPixelSize(R.dimen.seesea_touch_target)
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    })
                }
                entries.forEach { entry ->
                    val summary = listOf(entry.peerAlias, sizeLabel(entry.bytes))
                        .filter(String::isNotBlank).joinToString(" · ")
                    TransferHistoryPreference.addRow(body, entry, summary,
                        onOpen = { openHistory(entry) },
                        onRetry = { retryHistory(entry) },
                        onDelete = {
                            glassDialogBuilder(ctx)
                                .setTitle(entry.name)
                                .setMessage(R.string.nearby_delete_description)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(R.string.nearby_delete) { _, _ ->
                                    viewLifecycleOwner.lifecycleScope.launch {
                                        val removed = withContext(Dispatchers.IO) {
                                            runCatching { LocalSendTransferLog.remove(app, entry.id) }.getOrDefault(false)
                                        }
                                        if (!removed) toast(text(R.string.nearby_delete_failed))
                                        refreshHistory(category, true)
                                    }
                                }.show()
                        })
                }
                if (entries.isNotEmpty()) historyButton(body, text(R.string.history_clear_title)) {
                    glassDialogBuilder(ctx).setTitle(R.string.history_clear_title)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                val ok = withContext(Dispatchers.IO) { runCatching { LocalSendTransferLog.clear(app) }.isSuccess }
                                if (!ok) toast(text(R.string.nearby_delete_failed))
                                refreshHistory(category, true)
                            }
                        }.show()
                }
            })
        }
    }

    private var loadedRevision = -1L
    private var retryTarget: LocalSendProtocol.Device? = null
    private val retryPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = retryTarget
        retryTarget = null
        if (uri != null && target != null && LocalSendSettings.allowed(requireContext())) sendFiles(target, listOf(uri))
    }

    private fun openHistory(entry: LocalSendTransferLog.Entry) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val intent = withContext(Dispatchers.IO) { TransferHistoryPreference.viewIntent(ctx, entry) }
            if (intent == null) toast(text(R.string.history_unavailable))
            else runCatching { startActivity(Intent.createChooser(intent, entry.name)) }
                .onFailure { toast(text(R.string.history_no_viewer)) }
        }
    }

    private fun retryHistory(entry: LocalSendTransferLog.Entry) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val (peers, uri) = withContext(Dispatchers.IO) {
                val peers = runCatching { LocalSendService.get(ctx.applicationContext).peers() }.getOrDefault(emptyList())
                peers to TransferHistoryPreference.readable(ctx, entry)
            }
            fun resend(peer: LocalSendProtocol.Device) {
                if (uri != null) sendFiles(peer, listOf(uri))
                else {
                    retryTarget = peer
                    toast(text(R.string.i18n_link_reselect_file))
                    retryPicker.launch(arrayOf("*/*"))
                }
            }
            val peer = peers.singleOrNull { it.fingerprint.isNotBlank() && it.fingerprint == entry.fingerprint }
            when {
                peer != null -> resend(peer)
                peers.isEmpty() -> toast(text(R.string.history_offline))
                else -> glassDialogBuilder(ctx).setTitle(R.string.history_select_device)
                    .setItems(peers.map { it.alias + " · " + it.host }.toTypedArray()) { _, i -> resend(peers[i]) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }
    }

    private var historyLoad: kotlinx.coroutines.Job? = null

    private fun setChildrenEnabled(category: PreferenceCategory, enabled: Boolean) {
        for (i in 0 until category.preferenceCount) {
            category.getPreference(i).isEnabled = enabled
        }
    }

    private fun editSelfName() {
        val activity = activity ?: return
        val current = LocalSendSettings.alias(activity.applicationContext).ifBlank { Build.MODEL.orEmpty() }
        val field = EditText(activity).apply {
            setText(current)
            setSelection(current.length)
            isSingleLine = true
        }
        val dialog = glassDialogBuilder(activity)
            .setTitle(R.string.i18n_link_device_name_title)
            .setMessage(R.string.i18n_link_device_name_message)
            .setView(field)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.i18n_link_save, null)
            .create()
        dialog.setOnShowListener {
            // Keep the dialog open while the name is invalid, like the home page title dialog.
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = field.text.toString().trim()
                when {
                    name.isEmpty() -> toast(text(R.string.i18n_link_device_name_empty))
                    name.length > DeviceNameRules.MAX_NAME_CHARS -> toast(
                        text(R.string.i18n_link_device_name_too_long, DeviceNameRules.MAX_NAME_CHARS)
                    )
                    runCatching { DeviceNameRules.name(name) }.isFailure -> toast(
                        text(R.string.i18n_link_device_name_invalid)
                    )
                    else -> {
                        val context = requireContext().applicationContext
                        val applied = runCatching {
                            LocalSendSettings.setAlias(context, name)
                            if (LocalSendSettings.isEnabled(context)) {
                                // Re-announce: peers learn names from the discovery packet.
                                LocalSendService.get(context).refreshNearby()
                            }
                        }
                        if (applied.isFailure) {
                            toast(text(R.string.i18n_link_save_failed))
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        refresh(force = true)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun sizeLabel(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1) "%.1f MB".format(mb) else "%.1f KB".format(bytes / 1024.0)
    }

    private fun showPeerActions(peer: LocalSendProtocol.Device) {
        pendingPeer = peer
        selected.clear()
        selectedType = 0
        compose(peer)
    }

    private fun compose(peer: LocalSendProtocol.Device) {
        reopenComposer = false
        val ctx = requireContext()
        val panel = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val tabs = com.google.android.material.tabs.TabLayout(ctx)
        val body = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val send = com.google.android.material.button.MaterialButton(ctx)
        val dialog = glassDialogBuilder(ctx)
            .setTitle(peer.alias.ifBlank { peer.host })
            .setView(panel)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        composer = dialog
        val clips = NearbyClipboardPicker(ctx, viewLifecycleOwner.lifecycleScope, send)
        fun display() {
            body.removeAllViews()
            if (selectedType == 0) {
                clips.show(body)
            } else {
                val current = selected
                current.toList().forEach { uri ->
                    body.addView(android.widget.TextView(ctx).apply {
                        textSize = DesignTokens.Type.bodySp
                        text = uri.lastPathSegment.orEmpty().substringAfterLast('/') + "   ×"
                        setPadding(dp(8), dp(14), dp(8), dp(14))
                        setOnClickListener { current.remove(uri); display() }
                        val row = this
                        viewLifecycleOwner.lifecycleScope.launch {
                            val metadata = withContext(Dispatchers.IO) {
                                runCatching {
                                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME,
                                        OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                                        if (!cursor.moveToFirst()) return@use null
                                        val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                                        val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                                        name to if (column >= 0 && !cursor.isNull(column)) cursor.getLong(column) else -1L
                                    }
                                }.getOrNull()
                            }
                            if (metadata != null && !metadata.first.isNullOrBlank() && row.parent === body) {
                                val size = if (metadata.second >= 0) " · " + sizeLabel(metadata.second) else ""
                                row.text = metadata.first + size + "   ×"
                            }
                        }
                    })
                }
                body.addView(com.google.android.material.button.MaterialButton(ctx, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    setText(if (selected.isEmpty()) R.string.nearby_pick else R.string.nearby_add)
                    setOnClickListener {
                        dialog.dismiss()
                        picker.launch(arrayOf("*/*"))
                    }
                })
                send.text = text(R.string.nearby_send_files, selected.size)
                send.isEnabled = selected.isNotEmpty()
            }
        }
        listOf(R.string.clipboard, R.string.nearby_file).forEachIndexed { index, label ->
            tabs.addTab(tabs.newTab().setText(label), index == selectedType)
        }
        tabs.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                selectedType = tab.position
                display()
            }
            override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) = Unit
            override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) = Unit
        })
        send.setOnClickListener {
            if (selectedType == 0) {
                val value = clips.message()
                if (value.isBlank()) return@setOnClickListener
                if (value.toByteArray().size > LocalSendProtocol.MAX_CLIPBOARD_BYTES) {
                    toast(text(R.string.nearby_clip_limit))
                    return@setOnClickListener
                }
                sendText(peer, value)
            } else sendFiles(peer, selected.toList())
            dialog.dismiss()
        }
        panel.addView(tabs)
        panel.addView(android.widget.ScrollView(ctx).apply { addView(body) },
            android.widget.LinearLayout.LayoutParams(-1, -2, 1f))
        panel.addView(send)
        dialog.setOnDismissListener { clips.close() }
        panel.addView(android.widget.TextView(ctx).apply {
            textSize = DesignTokens.Type.bodySp
            setText(R.string.nearby_wait)
        })
        display()
        dialog.show()
    }

    private fun dp(value: Int): Int =
        (value * requireContext().resources.displayMetrics.density).toInt()

    private fun sendText(peer: LocalSendProtocol.Device, value: String) {
        toast(text(R.string.nearby_wait))
        val app = requireContext().applicationContext
        Thread {
            val result = runCatching { LocalSendService.get(app) }.fold(
                onSuccess = { it.sendTextResult(peer, value) },
                onFailure = { Result.failure(it) },
            )
            handler.post {
                if (!isAdded) return@post
                showLocalSendClipboardFeedback(result)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun sendFiles(peer: LocalSendProtocol.Device, uris: List<Uri>) {
        val app = requireContext().applicationContext
        toast(text(R.string.i18n_link_send_started))
        val cancelled = AtomicBoolean(false)
        val meter = TransferRate()
        val progress = ProgressDialog(requireContext()).apply {
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            isIndeterminate = true
            setProgressNumberFormat(null)
            setProgressPercentFormat(null)
            max = 100
            progress = 0
            setCancelable(true)
            setMessage(text(R.string.clipboard_sync_share_preparing))
            setButton(android.app.AlertDialog.BUTTON_NEGATIVE, text(R.string.i18n_link_cancel)) { _, _ ->
                cancelled.set(true)
                cancel()
            }
            setOnCancelListener { cancelled.set(true) }
            show()
        }
        Thread {
            val result = runCatching {
                LocalSendService.get(app).sendPicked(
                    peer = peer,
                    uris = uris,
                    onAwaitingApproval = {
                        handler.post {
                            if (isAdded && progress.isShowing)
                                progress.setMessage(text(R.string.nearby_confirm_wait))
                        }
                    },
                    progress = { index, sent, total ->
                        val rate = meter.label(app, index, sent, total)
                        handler.post {
                            if (!isAdded || !progress.isShowing) return@post
                            if (progress.isIndeterminate) {
                                progress.isIndeterminate = false
                                progress.setProgressPercentFormat(java.text.NumberFormat.getPercentInstance())
                            }
                            progress.setMessage(text(R.string.i18n_link_send_progress, index + 1, uris.size) + rate)
                            progress.progress = if (total > 0) ((sent * 100) / total).toInt() else 0
                        }
                    },
                    isCancelled = { cancelled.get() },
                )
            }.getOrElse { LocalSendSender.Result(0, uris.size, cancelled = false, failure = it) }
            handler.post {
                if (progress.isShowing) progress.dismiss()
                if (!isAdded || rows == null) return@post
                showLocalSendFileFeedback(result)
                // The service recorded the per-file outcome; show it in the journal right away.
                refresh(force = true)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun toast(message: String) {
        if (isAdded) Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TICK_MS = 3000L
    }
}
