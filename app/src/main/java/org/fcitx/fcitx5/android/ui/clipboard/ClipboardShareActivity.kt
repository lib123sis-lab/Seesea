/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.clipboard

import org.fcitx.fcitx5.android.data.clipboard.*

import org.fcitx.fcitx5.android.data.localsend.TransferRate
import org.fcitx.fcitx5.android.data.localsend.label
import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.localsend.LocalSendProtocol
import org.fcitx.fcitx5.android.data.localsend.LocalSendService
import org.fcitx.fcitx5.android.data.localsend.LocalSendSettings
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.startActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.localsend.LocalSendOutbox
import org.fcitx.fcitx5.android.design.DesignTokens

/** System share and keyboard clipboard use the same explicit recipient and transfer path. */
class ClipboardShareActivity : AppCompatActivity() {

    companion object {
        /** Opens the same explicit recipient chooser from either keyboard clipboard affordance. */
        fun open(context: android.content.Context, clip: ClipData): Boolean = runCatching {
            val item = clip.getItemAt(0)
            val mime = clip.description.getMimeType(0)
            context.startActivity(Intent(context, ClipboardShareActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = mime
                clipData = clip
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (item.uri != null) putExtra(Intent.EXTRA_STREAM, item.uri)
                else putExtra(Intent.EXTRA_TEXT, item.text)
            })
            true
        }.getOrDefault(false)

        const val MAX_ITEMS = 8
        const val PREF_UI = "clipboard-sync-ui"
        const val PREF_LAST_PEER = "last_send_peer"
        const val PHASE_PREPARING = 0
        const val PHASE_READY = 1
        const val PHASE_SENDING = 2
        const val PHASE_DONE = 3
    }

    private data class SharedItem(
        val uri: android.net.Uri?,
        val name: String,
        val size: Long,
        val message: String? = null
    )
    private class ProgressRow(
        val bar: LinearProgressIndicator,
        val percent: TextView
    )

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private val items = ArrayList<SharedItem>()
    private val progressRows = java.util.IdentityHashMap<SharedItem, ProgressRow>()
    private var peers: List<LocalSendProtocol.Device> = emptyList()
    private var target: LocalSendProtocol.Device? = null
    /** True once the user picked a device in this screen; multi-device shares ask first. */
    private var explicitTarget = false
    private var preparation: Job? = null
    private var phase = PHASE_PREPARING
    private var dropped = 0
    private var sendError: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val base = dp(20)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(base, base, base, base)
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurface))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(
                root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                MaterialButton(
                    this@ClipboardShareActivity, null, android.R.attr.borderlessButtonStyle
                ).apply {
                    setIconResource(R.drawable.ic_baseline_arrow_back_24)
                    iconTint = android.content.res.ColorStateList.valueOf(
                        color(com.google.android.material.R.attr.colorOnSurface)
                    )
                    iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                    text = ""
                    contentDescription = getString(R.string.clipboard_sync_share_cancel)
                    minWidth = dp(44)
                    minHeight = dp(44)
                    insetTop = 0
                    insetBottom = 0
                    setOnClickListener { requestClose() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            addView(
                TextView(this@ClipboardShareActivity).apply {
                    text = getString(R.string.clipboard_sync_share_title)
                    textSize = DesignTokens.Type.titleSp
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        root.addView(header)
        root.addView(
            TextView(this).apply {
                text = getString(R.string.clipboard_sync_share_subtitle)
                textSize = DesignTokens.Type.bodySp
                setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
                setPadding(0, dp(2), 0, dp(12))
            }
        )
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content)
        setContentView(scroll)

        val insetBase = intArrayOf(base, base, base, base)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(
                left = insetBase[0] + bars.left,
                top = insetBase[1] + bars.top,
                right = insetBase[2] + bars.right,
                bottom = insetBase[3] + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
        animateIn()
        prepare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (phase == PHASE_SENDING) return
        prepare(intent)
    }

    override fun onStart() {
        super.onStart()
        if (LocalSendSettings.allowed(this)) handler.postDelayed(poll, 1600L)
        ensureServiceStarted()
        if (phase == PHASE_READY) renderReady()
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!LocalSendSettings.allowed(this@ClipboardShareActivity)) {
                if (phase == PHASE_READY) renderReady()
                return
            }
            if (phase == PHASE_READY && peers.isEmpty()) renderReady()
            handler.postDelayed(this, 1600L)
        }
    }

    override fun onStop() {
        handler.removeCallbacks(poll)
        LocalSendService.leaveIfStarted(this)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        requestClose()
    }

    private fun requestClose() {
        if (phase != PHASE_SENDING) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.clipboard_sync_share_exit_confirm)
            .setNegativeButton(R.string.clipboard_sync_share_stay) { dialog, _ -> dialog.dismiss() }
            .setPositiveButton(R.string.clipboard_sync_share_leave) { _, _ -> finish() }
            .show()
    }

    // ---------------------------------------------------------------- preparing

    private fun prepare(intent: Intent?) {
        preparation?.cancel()
        phase = PHASE_PREPARING
        sendError = null
        items.clear()
        renderPreparing()
        preparation = lifecycleScope.launch {
            val sources = withContext(Dispatchers.IO) {
                runCatching { collectSources(intent) }.getOrDefault(emptyList<SharedItem>() to 0)
            }
            items.addAll(sources.first)
            dropped = sources.second
            phase = PHASE_READY
            renderReady()
        }
    }

    private fun collectSources(intent: Intent?): Pair<List<SharedItem>, Int> {
        if (intent == null) return emptyList<SharedItem>() to 0
        val found = ArrayList<SharedItem>()
        val messages = mutableListOf<String>()
        var omitted = 0
        fun atLimit(): Boolean {
            if (found.size + messages.size < MAX_ITEMS) return false
            omitted++
            return true
        }
        fun addUri(uri: android.net.Uri) {
            if (uri.scheme != "content" || atLimit()) return
            val name = LocalSendOutbox.resolveName(contentResolver, uri, found.size)
            found.add(SharedItem(uri, name, querySize(uri)))
        }

        fun addText(text: CharSequence) {
            if (text.isNotEmpty() && !atLimit()) messages.add(text.toString())
        }

        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                val item = clip.getItemAt(i)
                val uri = item.uri
                if (uri != null) {
                    addUri(uri)
                } else {
                    item.text?.let { addText(it) }
                    item.htmlText?.let { html ->
                        if (item.text == null) addText(android.text.Html.fromHtml(html, 0))
                    }
                }
            }
        }
        if (found.isEmpty()) {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                @Suppress("DEPRECATION")
                val streams = intent.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)
                streams?.forEach { if (it is android.net.Uri) addUri(it) }
            } else {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)
                if (stream is android.net.Uri) addUri(stream)
            }
            if (found.isEmpty()) {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { addText(it) }
            }
        }
        if (messages.isNotEmpty()) {
            val text = messages.joinToString("\n")
            found.add(SharedItem(null, getString(R.string.nearby_text), text.toByteArray().size.toLong(), text))
        }
        return found to omitted
    }

    private fun querySize(uri: android.net.Uri): Long {
        if (uri.scheme != "content") return -1L
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    val index = it.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !it.isNull(index)) it.getLong(index) else -1L
                } else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    // ---------------------------------------------------------------- rendering

    private fun renderPreparing() {
        content.removeAllViews()
        content.addView(body(getString(R.string.clipboard_sync_share_preparing)))
        content.addView(
            LinearProgressIndicator(this).apply {
                isIndeterminate = true
                layoutParams = LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(10) }
            }
        )
    }

    private fun renderReady() {
        content.removeAllViews()
        progressRows.clear()
        if (!LocalSendSettings.allowed(this)) {
            peers = emptyList()
            target = null
            content.addView(body(getString(R.string.nearby_master_off)))
            content.addView(primary(getString(R.string.clipboard_sync_share_open_sync)) { openSync() })
            content.addView(secondary(getString(R.string.clipboard_sync_share_cancel)) { finish() })
            return
        }
        reloadPeers()
        if (items.isEmpty()) {
            content.addView(body(getString(R.string.clipboard_sync_share_empty)))
            content.addView(primary(getString(R.string.clipboard_sync_share_cancel)) { finish() })
            return
        }
        if (!LocalSendSettings.isEnabled(this)) {
            content.addView(body(getString(R.string.nearby_unavailable)))
            content.addView(primary(getString(R.string.nearby_refresh)) {
                ensureServiceStarted()
                renderReady()
            })
            return
        }
        if (peers.isEmpty()) {
            content.addView(body(getString(R.string.clipboard_sync_share_no_peers)))
            content.addView(primary(getString(R.string.nearby_refresh)) {
                ensureServiceStarted()
                renderReady()
            })
            content.addView(secondary(getString(R.string.clipboard_sync_share_cancel)) { finish() })
            return
        }

        content.addView(itemSummaryCard())
        if (dropped > 0) {
            content.addView(
                body(getString(R.string.clipboard_sync_share_too_many)).apply {
                    setPadding(0, dp(4), 0, dp(4))
                }
            )
        }
        sendError?.let { message ->
            content.addView(
                TextView(this).apply {
                    text = message
                    textSize = DesignTokens.Type.bodySp
                    setTextColor(androidx.core.content.ContextCompat.getColor(this@ClipboardShareActivity, R.color.sync_status_offline))
                    setPadding(0, dp(8), 0, 0)
                }
            )
        }
        content.addView(primary(getString(R.string.clipboard_sync_share_send)) { startSending() })
        content.addView(secondary(getString(R.string.clipboard_sync_share_cancel)) { finish() })
    }

    private fun itemSummaryCard(): MaterialCardView = card {
        addView(body(getString(R.string.clipboard_sync_share_target)).apply {
            setPadding(0, 0, 0, dp(4))
        })
        val button = MaterialButton(this@ClipboardShareActivity, null, android.R.attr.borderlessButtonStyle).apply {
            text = target?.alias ?: peers.first().alias
            textSize = DesignTokens.Type.bodySp
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setIconResource(R.drawable.ic_baseline_arrow_drop_down_24)
            iconGravity = MaterialButton.ICON_GRAVITY_END
            iconPadding = 0
            minHeight = dp(44)
            insetTop = 0
            insetBottom = 0
            setOnClickListener { showPeerMenu(this) }
        }
        addView(button)
        addView(View(this@ClipboardShareActivity).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(6); bottomMargin = dp(6) }
            setBackgroundColor(
                ColorUtils.setAlphaComponent(
                    color(com.google.android.material.R.attr.colorOutline), 40
                )
            )
        })
        addView(body(getString(R.string.clipboard_sync_share_items, items.size)))
        items.forEach { item ->
            addView(LinearLayout(this@ClipboardShareActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
                addView(TextView(this@ClipboardShareActivity).apply {
                    text = fileIcon(item.name)
                    textSize = 16f
                    setPadding(0, 0, dp(8), 0)
                })
                addView(TextView(this@ClipboardShareActivity).apply {
                    text = item.name
                    textSize = DesignTokens.Type.bodySp
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(TextView(this@ClipboardShareActivity).apply {
                    text = if (item.size > 0) formatSize(item.size) else ""
                    textSize = DesignTokens.Type.bodySp
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
                })
            })
        }
    }

    private fun showPeerMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        peers.forEachIndexed { index, peer -> menu.menu.add(0, index, index, peer.alias) }
        menu.setOnMenuItemClickListener {
            target = peers.getOrNull(it.itemId)
            explicitTarget = true
            renderReady()
            true
        }
        menu.show()
    }

    private fun startSending() {
        if (peers.isEmpty()) {
            sendError = getString(R.string.clipboard_sync_share_no_peers)
            renderReady()
            return
        }
        val chosen = target?.takeIf { candidate ->
            peers.any { it.fingerprint.equals(candidate.fingerprint, ignoreCase = true) }
        }
        if (chosen == null) explicitTarget = false
        val peer = chosen ?: peers.first()
        // With several nearby devices, make the destination explicit before enqueueing.
        if (peers.size > 1 && !explicitTarget) {
            showTargetChooser()
            return
        }
        sendTo(peer)
    }

    private fun showTargetChooser() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.i18n_link_choose_receiver)
            .setItems(peers.map { it.alias }.toTypedArray()) { _, which ->
                target = peers[which]
                explicitTarget = true
                sendTo(peers[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun sendTo(peer: LocalSendProtocol.Device) {
        if (!LocalSendSettings.isEnabled(this)) {
            sendError = getString(R.string.nearby_unavailable)
            renderReady()
            return
        }
        val files = items.filter { it.uri != null }
        val message = items.firstNotNullOfOrNull { it.message }
        getSharedPreferences(PREF_UI, MODE_PRIVATE).edit()
            .putString(PREF_LAST_PEER, peer.fingerprint).apply()
        sendError = null
        phase = PHASE_SENDING
        val status = renderSending(files.isNotEmpty() && message == null)
        lifecycleScope.launch {
            val failed = withContext(Dispatchers.IO) {
                runCatching {
                    val service = LocalSendService.get(applicationContext)
                    val textError = message?.let { service.sendTextResult(peer, it).exceptionOrNull() }
                    val textFailures = if (textError != null) 1 else 0
                    if (textError is org.fcitx.fcitx5.android.data.localsend.LocalSendClient.ApprovalFailure) {
                        sendError = getString(when (textError.status) {
                            408 -> R.string.nearby_confirm_timeout
                            409 -> R.string.nearby_confirm_busy
                            else -> R.string.nearby_confirm_declined
                        })
                        return@runCatching items.size
                    }
                    if (files.isEmpty()) return@runCatching textFailures
                    val meter = TransferRate()
                    val result = service.sendPicked(peer, files.map { requireNotNull(it.uri) },
                        onAwaitingApproval = {
                            handler.post {
                                if (status.isAttachedToWindow) status.setText(R.string.nearby_confirm_wait)
                            }
                        }
                    ) { index, sent, total ->
                        val rate = meter.label(applicationContext, index, sent, total)
                        val item = files.getOrNull(index) ?: return@sendPicked
                        val pct = if (total > 0) (sent * 100 / total).toInt().coerceIn(0, 100) else 0
                        handler.post {
                            if (isFinishing || isDestroyed) return@post
                            if (status.visibility == View.VISIBLE) status.visibility = View.GONE
                            progressRows[item]?.apply {
                                bar.visibility = View.VISIBLE
                                bar.setProgressCompat(pct, true)
                                percent.visibility = View.VISIBLE
                                percent.text = "$pct% · ${formatSize(sent)} / ${formatSize(total)}$rate"
                            }
                        }
                    }
                    val approval = generateSequence(result.failure) { it.cause }
                        .filterIsInstance<org.fcitx.fcitx5.android.data.localsend.LocalSendClient.ApprovalFailure>()
                        .firstOrNull()
                    if (approval != null) sendError = getString(when (approval.status) {
                        408 -> R.string.nearby_confirm_timeout
                        409 -> R.string.nearby_confirm_busy
                        else -> R.string.nearby_confirm_declined
                    })
                    textFailures + if (result.cancelled) files.size - result.sent else result.failed
                }.getOrDefault(items.size)
            }
            phase = PHASE_DONE
            haptic(when {
                Build.VERSION.SDK_INT < 30 -> HapticFeedbackConstants.LONG_PRESS
                failed > 0 -> HapticFeedbackConstants.REJECT
                else -> HapticFeedbackConstants.CONFIRM
            })
            renderDone(failed)
        }
    }

    private fun renderSending(preparing: Boolean): TextView {
        content.removeAllViews()
        progressRows.clear()
        val status = body(getString(if (preparing) R.string.clipboard_sync_share_preparing else R.string.nearby_confirm_wait))
        content.addView(status)
        items.forEach { item ->
            val row = card {
                addView(TextView(this@ClipboardShareActivity).apply {
                    text = item.name
                    textSize = DesignTokens.Type.bodySp
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
                })
                val bar = LinearProgressIndicator(this@ClipboardShareActivity).apply {
                    max = 100
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) }
                }
                addView(bar)
                val percent = TextView(this@ClipboardShareActivity).apply {
                    visibility = View.GONE
                    textSize = DesignTokens.Type.bodySp
                    setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
                    setPadding(0, dp(4), 0, 0)
                }
                addView(percent)
                progressRows[item] = ProgressRow(bar, percent)
            }
            content.addView(row)
        }
        return status
    }

    private fun renderDone(failed: Int) {
        progressRows.clear()
        content.removeAllViews()
        val names = items.joinToString("、") { it.name }
        content.addView(
            TextView(this).apply {
                text = if (failed == 0) getString(R.string.clipboard_sync_transfer_done_toast, names)
                else getString(R.string.clipboard_sync_share_failed_count, failed, items.size)
                textSize = DesignTokens.Type.bodySp
                setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
                setPadding(0, dp(4), 0, dp(8))
            }
        )
        if (failed > 0) sendError?.let { content.addView(body(it)) }
        if (failed > 0) content.addView(secondary(getString(R.string.clipboard_sync_share_open_sync)) { openSync() })
        content.addView(primary(getString(R.string.clipboard_sync_share_done)) { finish() })
    }

    // ---------------------------------------------------------------- helpers

    private fun reloadPeers() {
        peers = try {
            LocalSendService.get(applicationContext).peers()
                .filter { peer -> peer.host.isNotBlank() }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.alias })
        } catch (_: Exception) {
            emptyList()
        }
        val preferred = getSharedPreferences(PREF_UI, MODE_PRIVATE).getString(PREF_LAST_PEER, null)
        val current = target?.takeIf { chosen ->
            peers.any { it.fingerprint.equals(chosen.fingerprint, ignoreCase = true) }
        }
        if (current != null) {
            target = current
        } else {
            target = peers.firstOrNull {
                it.fingerprint.equals(preferred, ignoreCase = true)
            } ?: peers.firstOrNull()
            explicitTarget = false
        }
    }

    private fun ensureServiceStarted() {
        if (LocalSendSettings.allowed(this)) LocalSendService.startFor(this, this)
    }

    private fun openSync() {
        startActivity<MainActivity> {
            action = Intent.ACTION_RUN
            putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, SettingsRoute.ClipboardSync)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        finish()
    }

    private fun haptic(type: Int) {
        root.performHapticFeedback(
            type,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }

    private fun animateIn() {
        val duration = try {
            android.provider.Settings.Global.getFloat(
                contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            )
        } catch (_: Exception) {
            1f
        }
        if (duration <= 0f) return
        content.alpha = 0f
        content.translationY = dp(10).toFloat()
        content.animate().alpha(1f).translationY(0f).setDuration(200L).start()
    }

    private fun card(build: LinearLayout.() -> Unit): MaterialCardView {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            build()
        }
        return MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            strokeWidth = dp(1)
            strokeColor = ColorUtils.setAlphaComponent(
                color(com.google.android.material.R.attr.colorOutline), 38
            )
            cardElevation = 0f
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
            addView(body)
        }
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = DesignTokens.Type.bodySp
        setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
        setLineSpacing(dp(1).toFloat(), 1f)
    }

    private fun primary(title: String, action: () -> Unit) =
        MaterialButton(this).apply {
            text = title
            textSize = DesignTokens.Type.bodySp
            minHeight = dp(44)
            insetTop = 0
            insetBottom = 0
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
            setOnClickListener { action() }
        }

    private fun secondary(title: String, action: () -> Unit) =
        MaterialButton(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = title
            textSize = DesignTokens.Type.bodySp
            minHeight = dp(40)
            insetTop = 0
            insetBottom = 0
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
            setOnClickListener { action() }
        }

    private fun color(attr: Int) = MaterialColors.getColor(window.decorView, attr)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun fileIcon(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".gif") || lower.endsWith(".webp") -> "🖼"
            lower.endsWith(".pdf") -> "📕"
            lower.endsWith(".txt") || lower.endsWith(".md") -> "📄"
            lower.endsWith(".zip") || lower.endsWith(".7z") || lower.endsWith(".rar") -> "🗜"
            lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") -> "🎬"
            lower.endsWith(".mp3") || lower.endsWith(".flac") || lower.endsWith(".wav") -> "🎵"
            else -> "📎"
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return if (index == 0) "${bytes} ${units[0]}"
        else String.format(java.util.Locale.getDefault(), "%.1f %s", value, units[index])
    }
}
