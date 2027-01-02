/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.translation.TranslationPanel
import org.fcitx.fcitx5.android.utils.DraftRecoveryStore
import timber.log.Timber
import kotlin.math.max

/** Selection commands and host callbacks share a single prediction history, including routed drafts. */
internal class EditorSelection(
    private val ime: FcitxInputMethodService,
    private val composition: EditorComposition,
    private val undo: EditorUndo,
    private val revisions: EditorRevisions,
    private val translator: () -> TranslationPanel?,
    private val ignoreSystemCursor: () -> Boolean,
) {
    private val selection = composition.selection
    private var cursorUpdateIndex = 0

    fun unbind() {
        cursorUpdateIndex = 0
    }

    private fun insert(ic: InputConnection, text: String, start: Int): Boolean {
        val next = start + text.length
        return selection.predictIfAccepted(next, next) { ic.commitText(text, 1) }
    }

    /** The shortcut targets the routed connection, including a translation draft. */
    suspend fun clearBoundEditor(ic: InputConnection, current: () -> Boolean): Boolean {
        if (!current()) return false
        composition.partial.take() // also cancel the delayed partial-candidate commit
        composition.latestPanelPreedit = ""
        composition.forgetRemainder()
        undo.invalidateCommitRecovery()
        composition.resetComposingState()
        PreeditLifecycle.onCompositionClosed()
        undo.commitHistory.clear()
        DraftRecoveryStore.clear(ime)
        val panel = translator()
        if (panel != null) {
            if (ic !== panel.connection) return false
            panel.clearDraft()
            return true
        }
        val previous = selection.latest
        if (!ic.clearConfirmedEditorSelection(previous.start, previous.end, current)) return false
        selection.predict(0)
        return true
    }

    /** Preserve a visible reading once before changing the selection or inserting a clip. */
    fun finishBoundComposition(ic: InputConnection, local: String?) {
        composition.flushPendingPartialText("editor-command")
        if (composition.composing.isEmpty() && !local.isNullOrEmpty()) {
            insert(ic, local, selection.latest.start)
        }
        composition.finishComposing()
        translator()?.showPreedit("")
    }

    // The translation draft interprets every editor action as a request to translate.
    fun performBoundAction(ic: InputConnection, action: Int): Boolean =
        translator() == null && ic === ime.currentInputConnection && ic.performEditorAction(action)

    fun selectAllBoundText(ic: InputConnection): Boolean {
        val panel = translator() ?: return ic.performContextMenuAction(android.R.id.selectAll)
        val length = panel.connection.editable?.length ?: return false
        if (ic !== panel.connection || !ic.setSelection(0, length)) return false
        // The draft's cursor callback reports only the end. Paste replaces the whole range.
        selection.resetTo(0, length)
        return true
    }

    fun pasteBoundText(ic: InputConnection, text: String?): Boolean {
        // Delegate non-text clips to the host. Never forward a draft action to that host.
        val start = selection.latest.start
        val accepted = if (text == null) {
            translator() == null && ic.performContextMenuAction(android.R.id.paste)
        } else {
            insert(ic, text, start)
        }
        if (accepted) {
            undo.invalidateCommitRecovery()
            undo.commitHistory.recordPaste(text, start, PasswordFieldPolicy.allowsLearning(ime.currentInputEditorInfo))
        }
        return accepted
    }

    fun deleteSelection() {
        val lastSelection = selection.latest
        if (lastSelection.isEmpty()) return
        selection.predict(lastSelection.start)
        ime.currentInputConnection?.commitText("", 1)
        // The editor content changed under the IME: invalidate the preedit render generation.
        PreeditLifecycle.onSelectionChanged()
    }

    fun applySelectionOffset(offsetStart: Int, offsetEnd: Int) {
        if (offsetStart == offsetEnd) translator()?.let {
            it.moveCaret(offsetStart)
            return
        }
        val lastSelection = selection.latest
        ime.currentInputConnection?.also {
            val start = max(lastSelection.start + offsetStart, 0)
            val end = max(lastSelection.end + offsetEnd, 0)
            if (start > end) return
            selection.predict(start, end)
            it.setSelection(start, end)
        }
    }

    fun cancelSelection() {
        val lastSelection = selection.latest
        if (lastSelection.isEmpty()) return
        val end = lastSelection.end
        selection.predict(end)
        ime.currentInputConnection?.setSelection(end, end)
    }

    /** Restore the range owned by a cancelled gesture without touching a newer editor. */
    fun restoreGestureSelection(
        owner: Long, movement: Long, connection: InputConnection?, start: Int, end: Int
    ) {
        if (connection == null || connection !== ime.currentInputConnection || owner != ime.inputSessionId ||
            movement != ime.directEditGeneration || start < 0 || end < 0) return
        selection.predictIfAccepted(start, end) { connection.setSelection(start, end) }
    }

    fun onSelection(start: Int, end: Int, candidatesStart: Int, candidatesEnd: Int) {
        cursorUpdateIndex += 1
        // Even a predicted move can close the host composing range.
        PreeditLifecycle.onHostComposingChanged(candidatesStart, candidatesEnd)
        val updateIndex = cursorUpdateIndex
        if (selection.consume(start, end)) return
        ime.traceArithmeticOffer { "unexpectedSelection start=$start end=$end expected=${selection.latest.start}/${selection.latest.end}" }
        revisions.cursorChanged()
        ArithmeticCommittedSuggestions.inputDispatched()
        selection.resetTo(start, end)
        PreeditLifecycle.onSelectionChanged()

        val session = ime.inputSessionId
        val editor = ime.currentInputConnection ?: return
        fun current() = session == ime.inputSessionId && editor === ime.currentInputConnection
        fun latest() = current() && updateIndex == cursorUpdateIndex

        if (composition.composing.isEmpty()) {
            // A bare reset may commit stale engine text at the new cursor.
            ime.postFcitxJob {
                if (latest()) {
                    sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                    reset()
                }
            }
            return
        }
        if (start != end) return
        if (composition.composing.contains(start)) {
            if (ignoreSystemCursor()) return
            val position = start - composition.composing.start
            if (position == composition.composingText.cursor) return
            val codePointPosition = composition.composingText.codePointCountUntil(position)
            ime.postFcitxJob {
                if (!latest()) return@postFcitxJob
                Timber.d("handleCursorUpdate: move fcitx cursor to $codePointPosition")
                moveCursor(codePointPosition)
            }
            return
        }
        // Leaving the composing range must finish it even if another cursor update follows.
        Timber.d("handleCursorUpdate: focus out/in")
        composition.resetComposingState()
        ime.currentInputConnection?.finishComposingText()
        PreeditLifecycle.onSelectionChanged()
        ime.postFcitxJob {
            if (!current()) return@postFcitxJob
            sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
            focus(false)
            focus(true)
        }
    }
}
