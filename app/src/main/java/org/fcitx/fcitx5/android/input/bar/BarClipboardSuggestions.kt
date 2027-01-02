/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.bar.ui.IdleUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.ClipboardSuggestionUi
import org.fcitx.fcitx5.android.input.inline.InlineSuggestionPolicy
import org.fcitx.fcitx5.android.utils.AppUtil

/** Each offer belongs to one editor. Check its identity again on every action. */
internal class BarClipboardSuggestions(
    private val context: Context,
    private val service: FcitxInputMethodService,
    private val ui: () -> IdleUi,
    private val password: () -> Boolean,
    private val changed: () -> Unit,
) {
    private val idleUi get() = ui()
    private val prefs = AppPrefs.getInstance().clipboard
    private val clipboardItemTimeout = prefs.clipboardItemTimeout
    val fresh get() = clipboardOffer != null

    fun register() {
        ClipboardManager.lastEntry?.let {
            if (ClipboardSuggestionGate.remainingMs(clipboardItemTimeout.getValue(),
                    it.sensitive, it.timestamp, System.currentTimeMillis()) > 0L) {
                onClipboardUpdateListener.onUpdate(it)
            }
        }
        ClipboardManager.addOnUpdateListener(onClipboardUpdateListener)
        prefs.clipboardListening.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        clipboardItemTimeout.registerOnChangeListener(onClipboardTimeoutUpdateListener)
    }

    fun invalidate() {
        clipboardRevision.incrementAndGet()
        clear()
    }

    private var clipboardTimeoutJob: Job? = null
    private val clipboardRevision = java.util.concurrent.atomic.AtomicLong()
    private data class ClipboardOffer(
        val entry: ClipboardEntry,
        val session: Long,
        val revision: Long,
        val connection: android.view.inputmethod.InputConnection,
        val expiresAt: Long? = null,
    )
    private var clipboardOffer: ClipboardOffer? = null

    private fun activeOffer(): ClipboardOffer? {
        val offer = clipboardOffer ?: return null
        return offer.takeIf {
            ClipboardSuggestionGate.accepts(
                it.session, service.inputSessionId, it.revision, clipboardRevision.get(),
                it.expiresAt, android.os.SystemClock.elapsedRealtime(),
                prefs.clipboardListening.getValue(),
                it.connection === service.currentInputConnection, password(),
            )
        }
    }

    private fun clear() {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        clipboardOffer = null
        idleUi.clipboardUi.clearSuggestion()
        changed()
    }

    @Keep
    private val onClipboardUpdateListener =
        ClipboardManager.OnClipboardUpdateListener { entry ->
            val revision = clipboardRevision.incrementAndGet()
            val session = service.inputSessionId
            service.lifecycleScope.launch {
                if (revision != clipboardRevision.get() || session != service.inputSessionId) return@launch
                val connection = service.currentInputConnection
                if (!prefs.clipboardListening.getValue() || connection == null ||
                    !InlineSuggestionPolicy.shouldOffer(entry.text, true, password()) ||
                    !ClipboardSuggestionGate.matchesField(service.currentInputEditorInfo?.inputType ?: 0,
                        entry.text, VerificationCode
                            .extractForLocalFill(entry.text) != null)) {
                    clear()
                    return@launch
                }
                clipboardOffer = ClipboardOffer(entry, session, revision, connection)
                idleUi.clipboardUi.showSuggestion(entry.text)
                renewTimeout()
                changed()
            }
        }

    @Keep
    private val onClipboardSuggestionUpdateListener =
        ManagedPreference.OnChangeListener<Boolean> { _, it ->
            if (!it) {
                invalidate()
            }
        }

    @Keep
    private val onClipboardTimeoutUpdateListener =
        ManagedPreference.OnChangeListener<Int> { _, _ ->
            if (idleUi.currentState == IdleUi.State.Clipboard) renewTimeout()
        }

    private fun renewTimeout(startAt: Long = android.os.SystemClock.elapsedRealtime()) {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        val offer = clipboardOffer ?: return
        val timeout = ClipboardSuggestionGate.remainingMs(
            clipboardItemTimeout.getValue(), offer.entry.sensitive ||
                VerificationCode.extractForLocalFill(offer.entry.text) != null,
            offer.entry.timestamp, System.currentTimeMillis()
        )
        val expiresAt = startAt + timeout
        clipboardOffer = offer.copy(expiresAt = expiresAt)
        val remaining = expiresAt - android.os.SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            clear()
            return
        }
        clipboardTimeoutJob = service.lifecycleScope.launch {
            delay(remaining)
            clear()
        }
    }

    fun bind(clipboardUi: ClipboardSuggestionUi) {
        clipboardUi.fillCodeButton.setOnClickListener {
            // Revalidate the current offer and derive the code again at the moment of the tap.
            val code = activeOffer()?.entry?.text?.let {
                VerificationCode.extractForLocalFill(it)
            }
            if (code != null) service.commitText(code)
            clear()
        }
        clipboardUi.sendCodeButton.setOnClickListener {
            val text = activeOffer()?.entry?.text
            if (text.isNullOrBlank() || !org.fcitx.fcitx5.android.ui.clipboard.ClipboardShareActivity.open(
                    context, android.content.ClipData.newPlainText("Seesea", text)
                )
            ) {
                android.widget.Toast.makeText(context, R.string.i18n_m2_bar_send_failed, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        clipboardUi.bindSuggestionActions(
            onClick = {
                activeOffer()?.let { service.commitText(it.entry.text) }
                clear()
            },
            onLongClick = {
                activeOffer()?.entry?.let {
                    // Starting the edit activity from an IME window can fail if the target
                    // activity is missing or the process is being torn down; never crash
                    // the keyboard because of it.
                    runCatching { AppUtil.launchClipboardEdit(context, it.id, true) }
                        .onFailure { error -> timber.log.Timber.w(error, "Clipboard edit activity could not be started") }
                }
            },
        )
    }
}
