// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import androidx.lifecycle.lifecycleScope
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction

/** Only unsent letters may wait for the host's search-clear restart. */
internal class SearchKeyDispatch(private val ime: FcitxInputMethodService, private val caret: () -> Int) {
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { onTimeout() }

    private fun onTimeout() {
        val batch = pending ?: return
        val remaining = batch.until - SystemClock.uptimeMillis()
        if (batch.unverified > 0 && remaining > 0) {
            handler.postDelayed(timeout, remaining)
        } else flush()
    }
    private var pending: Pending? = null
    private var clearedUntil = 0L

    // Selection may already have collapsed when the tap arrives, while
    // restartInput is still queued in the application.
    fun selectionChanged(old: Int, start: Int, end: Int) {
        if (start != 0 || end != 0) clearedUntil = 0L
        else if (old > 0) {
            clearedUntil = SystemClock.uptimeMillis() + RESTART_WINDOW
            // Only the first collapse, before handleCursorUpdate increments movement.
            pending?.takeIf { it.movement == ime.directEditGeneration && it.session == ime.inputSessionId &&
                it.connection === ime.currentInputConnection }?.let { batch ->
                batch.collapse = true
                val count = batch.keys.size
                // A host can clear its text without calling restartInput. Wait for
                // handleCursorUpdate to advance the revision before checking it.
                handler.post {
                    if (pending === batch && batch.awaitingClear(ime.directEditGeneration)) {
                        verifyEmpty(batch, count)
                    }
                }
            }
        }
    }

    private class Pending(val field: SearchField, val connection: InputConnection,
                          val session: Long, val movement: Long, val until: Long, val focusReadyAt: Long? = null) {
        val keys = ArrayList<FcitxKeyAction>(3)
        var collapse = false
        var unverified = 0
        var verifiedMovement = movement
        fun awaitingClear(current: Long) = field.isSearchCollapse(collapse, movement, current)
    }

    private fun field(info: EditorInfo?): SearchField? {
        val binding = ime.currentInputBinding ?: return null
        if (info == null || info.fieldId <= 0 || info.packageName.isNullOrBlank() ||
            info.imeOptions and EditorInfo.IME_MASK_ACTION != EditorInfo.IME_ACTION_SEARCH ||
            (info.inputType and android.text.InputType.TYPE_MASK_CLASS) != android.text.InputType.TYPE_CLASS_TEXT ||
            info.inputType and android.text.InputType.TYPE_MASK_VARIATION != 0 ||
            ime.isEnglishKeyboardActive()) return null
        return SearchField(binding.uid, binding.connectionToken ?: return null, info.packageName, info.fieldId, info.inputType)
    }

    fun dispatch(key: FcitxKeyAction) {
        val connection = ime.currentInputConnection ?: return cancel()
        if ((key.act.singleOrNull() ?: ' ') !in 'a'..'z') {
            flush()
            return send(key)
        }
        val waiting = pending
        if (waiting != null) {
            if (waiting.session == ime.inputSessionId && waiting.connection === connection &&
                (waiting.movement == ime.directEditGeneration || waiting.awaitingClear(ime.directEditGeneration)) &&
                waiting.keys.size < 6) {
                waiting.keys.add(key)
                return
            }
            flush()
        }
        // Only probe after a populated field or a recent collapse. No polling on
        // ordinary editors, ongoing preedit, passwords, or empty search boxes.
        val collapsed = SystemClock.uptimeMillis() < clearedUntil
        val owner = if ((caret() > 0 || collapsed) && !ime.draftComposing()) field(ime.currentInputEditorInfo) else null
        if (owner != null) {
            val now = SystemClock.uptimeMillis()
            val wait = Pending(owner, connection, ime.inputSessionId, ime.directEditGeneration, now + RESTART_WINDOW)
            pending = wait
            wait.keys.add(key)
            handler.postDelayed(timeout, RESTART_WINDOW)
            ime.lifecycleScope.launch {
                delay(16)
                if (pending !== wait) return@launch
                val populated = withContext(Dispatchers.IO) {
                    runCatching { connection.getTextBeforeCursor(1, 0)?.isNotEmpty() == true }.getOrDefault(false)
                }
                if (pending !== wait || !populated || wait.movement != ime.directEditGeneration) return@launch
                // Some hosts still answer from the old connection on the clear
                // frame. Never release the first key on that stale answer alone.
                delay(48)
                if (pending !== wait || wait.collapse) return@launch
                val stillPopulated = withContext(Dispatchers.IO) {
                    runCatching { connection.getTextBeforeCursor(1, 0)?.isNotEmpty() == true }.getOrDefault(false)
                }
                if (pending === wait && stillPopulated && wait.movement == ime.directEditGeneration) flush()
            }
        } else send(key)
    }

    /** Rebind only unsent keys, never a commit. A cursor move to the
     * beginning of a nonempty field has text on the right and must fail. */
    private fun verifyEmpty(batch: Pending, count: Int) {
        val movement = ime.directEditGeneration
        batch.verifiedMovement = movement
        batch.unverified = count
        ime.lifecycleScope.launch {
            val empty = withContext(Dispatchers.IO) {
                runCatching {
                    batch.connection.getTextBeforeCursor(1, 0)?.isEmpty() == true &&
                        batch.connection.getTextAfterCursor(1, 0)?.isEmpty() == true
                }.getOrDefault(false)
            }
            if (pending !== batch || movement != ime.directEditGeneration ||
                batch.connection !== ime.currentInputConnection || batch.session != ime.inputSessionId ||
                field(ime.currentInputEditorInfo) != batch.field || !empty || caret() != 0 ||
                SystemClock.uptimeMillis() > batch.until) return@launch
            batch.unverified = 0
            if (batch.focusReadyAt != null && SystemClock.uptimeMillis() >= batch.focusReadyAt) flush()
        }
    }

    fun started(info: EditorInfo, restarting: Boolean) {
        clearedUntil = 0L
        val old = pending
        cancel()
        if (!restarting || info.initialSelStart != 0 || info.initialSelEnd != 0) return
        val owner = field(info) ?: return
        val connection = ime.currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        // Let both startInput and startInputView enqueue their focus work first.
        // Hold any new taps in the same batch so they cannot pass earlier taps.
        // Focus settles independently of the empty-editor IPC. Never renew an old key's deadline.
        val deadline = old?.until?.takeIf { it >= now && owner == old.field } ?: (now + RESTART_WINDOW)
        val next = Pending(owner, connection, ime.inputSessionId, ime.directEditGeneration,
            deadline, now + FOCUS_DELAY)
        pending = next
        if (old != null && old.field.accepts(owner, restarting, info.initialSelStart, info.initialSelEnd,
                old.until - now) && next.session == old.session + 1 &&
            (old.movement == next.movement || old.awaitingClear(next.movement))) {
            if (old.awaitingClear(next.movement)) {
                next.keys.addAll(old.keys)
                verifyEmpty(next, next.keys.size)
            } else {
                for (index in old.unverified until old.keys.size) next.keys.add(old.keys[index])
            }
        }
        handler.postDelayed(timeout, FOCUS_DELAY)
    }

    fun flush() {
        val old = pending ?: return
        cancel()
        // Never deliver a queued batch after the editor has gone into the background.
        if (ime.isInputViewShown && old.connection === ime.currentInputConnection && old.session == ime.inputSessionId &&
            old.verifiedMovement == ime.directEditGeneration) {
            for (index in old.unverified until old.keys.size) send(old.keys[index])
        }
    }

    fun cancel() {
        clearedUntil = 0L
        if (pending == null) return
        handler.removeCallbacks(timeout)
        pending = null
    }

    private fun send(key: FcitxKeyAction) {
        val session = ime.inputSessionId
        val editor = ime.currentInputConnection ?: return
        if (key.act.length == 1 && key.act[0] in 'a'..'z' &&
            key.states == org.fcitx.fcitx5.android.core.KeyStates.Virtual && !ime.isEnglishKeyboardActive()) {
            ime.postLetter(key, editor)
            return
        }
        val queued = if (BuildConfig.DEBUG) System.nanoTime() else 0L
        ime.postFcitxJob {
            if (session == ime.inputSessionId && editor === ime.currentInputConnection) {
                val started = if (BuildConfig.DEBUG) System.nanoTime() else 0L
                sendKey(key.act, key.states.states, key.code)
                if (BuildConfig.DEBUG) {
                    val sent = System.nanoTime()
                    NineKeyPerf.recordMicros("engine.queue", (started - queued) / 1000)
                    NineKeyPerf.recordMicros("engine.job", (sent - started) / 1000)
                }
            }
        }
    }
}

private const val FOCUS_DELAY = 80L
private const val RESTART_WINDOW = 350L

internal data class SearchField(val uid: Int, val token: Any, val pkg: String, val id: Int, val type: Int) {
    fun isSearchCollapse(collapse: Boolean, before: Long, current: Long) =
        collapse && current == before + 1

    fun accepts(next: SearchField?, restarting: Boolean, start: Int, end: Int, remaining: Long) =
        restarting && remaining in 0..RESTART_WINDOW && start == 0 && end == 0 && this == next
}
