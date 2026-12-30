/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.preedit.CommittedCandidateFilter
import org.fcitx.fcitx5.android.input.preedit.DeleteBeforeCursorPlanner
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.data.prefs.AppPrefs

/** Owns editor-scoped deletion, the verified undo history and the short-lived pinyin recovery ticket. */
internal class EditorUndo(
    private val ime: FcitxInputMethodService,
    private val composition: EditorComposition,
    private val translating: () -> Boolean,
) {
    private val selection = composition.selection

    val commitHistory = EditorCommitHistory()

    /**
     * U5：长按退格刚执行过撤销。同一次按压残留的 Repeat 退格事件一律不再删字，
     * 直到退格键抬起或下一次按下（[resetUndoCommitGuard]）。
     */
    private var undoJustRanForPress = false

    val learning by lazy {
        org.fcitx.fcitx5.android.input.learning.EditorLearningSession(
            ime.applicationContext, ime.lifecycleScope, { ime.currentInputEditorInfo }, composition::currentSessionCode
        )
    }

    @Volatile private var recovery: PinyinRecovery? = null

    private val expiry by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun armRecovery(word: String, code: String, start: Int, ic: InputConnection, dispatch: Long) {
        val snapshot = ime.learningEvidenceSnapshot(false) ?: return
        if (snapshot.offset != 0 || snapshot.cursor != start + word.length ||
            !snapshot.text.regionMatches(start, word, 0, word.length)) return
        val ticket = PinyinRecovery(word, code, start, snapshot.text, ic, ime.inputSessionId,
            ime.directEditGeneration, dispatch, SystemClock.elapsedRealtime())
        recovery = ticket
        expiry.postDelayed({ if (recovery === ticket) recovery = null }, PinyinRecovery.WINDOW_MS)
    }

    fun dropRecovery() {
        recovery = null
    }

    fun resetPress() {
        undoJustRanForPress = false
    }

    fun invalidateCommitRecovery() {
        recovery = null
        forgetLastCommit()
    }

    private fun forgetLastCommit() {
        learning.lastCommittedLength = 0
        learning.lastCommittedAtMs = 0L
        learning.lastCommittedWord = null
        learning.lastCommittedCode = null
    }

    fun handleDeleteSurrounding(before: Int, after: Int) {
        val ic = ime.currentInputConnection ?: return
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.clearArmed()
        if (before > 0) {
            selection.predictOffset(-before)
        }
        ic.deleteAroundCursor(before, after)
    }

    fun handleBackspaceKey() {
        if (undoJustRanForPress) return
        val caret = selection.latest
        val selected = caret.isNotEmpty()
        // Only editors that explicitly opted in support direct deletion.
        val info = ime.currentInputEditorInfo
        val direct = info.privateImeOptions == FcitxInputMethodService.DeleteSurroundingFlag &&
            info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_NULL
        val action = EditorDeletion.backspace(direct, selected, caret.start)
        val legacyDirect = Build.VERSION.SDK_INT < Build.VERSION_CODES.N && action == EditorDeletion.Backspace.CODE_POINT
        val prefix = if (legacyDirect) ime.currentInputConnection?.getTextBeforeCursor(2, 0)?.toString() else null
        if (selected) selection.predict(caret.start)
        else if (caret.start > 0) {
            val units = if (legacyDirect && prefix != null) {
                LegacyCursorDeletion.units(prefix, 1, before = true) ?: return
            } else 1
            selection.predictOffset(-units)
        }
        learning.noteDeletedAfterCommitIfRecent()
        when (action) {
            EditorDeletion.Backspace.KEY_EVENT -> ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            EditorDeletion.Backspace.SELECTION -> ime.currentInputConnection.commitText("", 0)
            EditorDeletion.Backspace.CODE_POINT -> {
                // If the editor hides its text, leave one ordinary backspace to the editor.
                if (legacyDirect && prefix == null) ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                else ime.currentInputConnection.deleteAroundCursor(1, 0, prefix)
            }
        }
    }

    /** A long press consumes one verified commit. False lets the caller resume ordinary repeat. */
    fun undoLastCommitAfterLongPress(): Boolean {
        if (!canUndoLastCommit(
                nowMs = SystemClock.elapsedRealtime(),
                lastCommitAtMs = learning.lastCommittedAtMs,
                preeditEmpty = composition.composingText.isEmpty(),
                committedLength = learning.lastCommittedLength
            )
        ) return false
        val ic = ime.currentInputConnection ?: return false
        val length = learning.lastCommittedLength
        // 光标前真的还有那一段上字文本才删：用户可能已自行清空/改写，绝不越界删别人的内容。
        val before = ic.getTextBeforeCursor(length * 2, 0)?.toString().orEmpty()
        if (before.isEmpty()) return false
        val word = learning.lastCommittedWord
        if (!word.isNullOrEmpty() && !before.endsWith(word)) return false
        val available = DeleteBeforeCursorPlanner.codePointCount(before)
        // 一次性消费撤销机会，连续两次长按不会删掉更早的内容。
        forgetLastCommit()
        repeat(minOf(length, available)) { handleBackspaceKey() }
        // 手指仍按着：本次按压残留的 Repeat 事件不得继续删字。
        undoJustRanForPress = true
        return true
    }

    /** U5：退格键新的按下/抬起序列开始，解除撤销守卫，恢复普通长按连删。 */
    fun resetUndoCommitGuard() {
        undoJustRanForPress = false
        recovery?.gesture(ime.keyDispatchEpoch)
    }

    private fun deleteBeforeCursor(count: Int): Boolean {
        val ic = ime.currentInputConnection ?: return false
        val safeCount = EditorDeletion.boundedCount(count) { ic.getTextBeforeCursor(it, 0) }
        if (safeCount == 0) return false
        learning.noteDeletedAfterCommitIfRecent()
        if (!ic.deleteAroundCursor(safeCount, 0)) return false
        // A preedit render queued before the delete no longer has a valid caret.
        PreeditLifecycle.onSelectionChanged()
        return true
    }

    private fun deleteSpan(span: EditorDeletion.Span): Boolean {
        val ic = ime.currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(span.window, 0)?.toString().orEmpty()
        return before.isNotEmpty() && deleteBeforeCursor(span.count(before))
    }

    fun deleteWordBeforeCursor() = deleteSpan(EditorDeletion.Span.WORD)

    // The engine must consume an active composition before the editor loses text.
    fun deleteWordBeforeCursorForRepeat() =
        !undoJustRanForPress && composition.composingText.isEmpty() && deleteWordBeforeCursor()

    fun deleteSentenceBeforeCursor() = deleteSpan(EditorDeletion.Span.SENTENCE)

    /** Gesture or bound undo only at the original caret with the complete commit still present. */
    fun undoLastCommit(): Boolean {
        val ic = ime.currentInputConnection ?: return false
        val caret = selection.latest
        if (ime.draftComposing() || composition.partial.pending.isNotEmpty() || caret.start < 0 ||
            caret.start != caret.end || !ic.getSelectedText(0).isNullOrEmpty()) return false
        val text = commitHistory.popMatching(caret.start) { ic.getTextBeforeCursor(it, 0) } ?: return false
        // The verified window uses UTF-16 units, but the delete count must be code points
        // so a commit ending in an emoji does not leave half a surrogate pair behind.
        val next = caret.start - text.length
        val deleted = selection.predictIfAccepted(next, next) {
            deleteBeforeCursor(DeleteBeforeCursorPlanner.codePointCount(text))
        }
        // U5: the two-finger undo already took this run back; do not let a later long-press
        // backspace "undo" the text that now sits behind the caret instead.
        if (deleted) invalidateCommitRecovery()
        return deleted
    }

    fun canRecoverPinyin() = !ime.isEnglishKeyboardActive() && !translating() && composition.editorActive &&
        ime.isInputViewShown && !AppPrefs.getInstance().internal.nineKeyKeyboard.getValue() &&
        PasswordFieldPolicy.allowsLearning(ime.currentInputEditorInfo) &&
        org.fcitx.fcitx5.android.input.candidates.EnglishHabit.permitted(true, true, ime.currentInputEditorInfo?.inputType) &&
        composition.composing.isEmpty() && composition.partial.pending.isEmpty() && NineKeyLocalCandidates.preedit() == null

    /** Verify the exact range twice. Never delete or synthesize DEL if the editor refuses the edit. */
    private fun reopenCandidate(ticket: PinyinRecovery, ic: InputConnection): Boolean {
        fun owned() = ticket.owns(ime.currentInputConnection, ime.inputSessionId, ime.directEditGeneration,
            ime.keyDispatchEpoch, SystemClock.elapsedRealtime()) && canRecoverPinyin() && !PreeditLifecycle.isComposing
        fun matches(selected: Boolean): Boolean {
            val request = android.view.inputmethod.ExtractedTextRequest().apply {
                hintMaxChars = 2048
                flags = InputConnection.GET_TEXT_WITH_STYLES
            }
            val state = ic.getExtractedText(request, 0) ?: return false
            val value = state.text ?: return false
            if (value is android.text.Spanned && value.getSpans(0, value.length, Any::class.java)
                    .any { value.getSpanFlags(it) and android.text.Spanned.SPAN_COMPOSING != 0 }) return false
            return state.startOffset == 0 && state.partialStartOffset == -1 && state.partialEndOffset == -1 &&
                ticket.matches(value, state.selectionStart, state.selectionEnd, selected) && owned()
        }
        val start = ticket.start
        val end = ticket.end
        if (!owned() || ic !== ticket.connection || selection.latest.start != end || selection.latest.end != end ||
            !matches(false)) return false
        if (!selection.predictIfAccepted(start, end) { ic.setSelection(start, end) }) return false
        if (!matches(true)) return false
        val target = start + ticket.code.length
        if (!selection.predictIfAccepted(target, target) { ic.setComposingText(ticket.code, 1) }) {
            if (matches(true)) selection.predictIfAccepted(end, end) { ic.setSelection(end, end) }
            return false
        }
        if (ic.getTextBeforeCursor(ticket.code.length, 0)?.toString() != ticket.code || !owned()) return false
        commitHistory.discardIfLast(ticket.word)
        CommittedCandidateFilter.clear()
        learning.noteDeletedAfterCommitIfRecent()
        composition.recordSeatedSpelling(start, ticket.code)
        return true
    }

    /** Backspace edits the remaining spelling once the selected text has been written to the editor. */
    internal suspend fun backspacePartialRemainder(
        engine: FcitxAPI,
        owner: Long,
        connection: InputConnection,
    ): Boolean {
        val preedit = engine.inputPanelCached.preedit
        val raw = preedit.toString()
        val ticket = recovery
        if (ticket != null && raw.isEmpty() && engine.clientPreeditCached.toString().isEmpty() &&
            engine.inputMethodEntryCached.uniqueName == "pinyin" &&
            ticket.owns(connection, owner, ime.directEditGeneration, ime.keyDispatchEpoch, SystemClock.elapsedRealtime())) {
            val reopened = withContext(Dispatchers.Main.immediate) {
                if (ticket !== recovery) return@withContext false
                recovery = null
                runCatching { reopenCandidate(ticket, connection) }.getOrDefault(false)
            }
            if (reopened && owner == ime.inputSessionId && connection === ime.currentInputConnection &&
                ticket.movement == ime.directEditGeneration && ime.keyDispatchEpoch == ticket.epoch + 3) {
                engine.replaceEngineRemainder(ticket.code)
            }
            // This tap was reserved for recovery. Failure must never turn into deletion.
            return true
        }

        return composition.backspaceRemainder(engine, owner, connection, preedit, raw)
    }
}
