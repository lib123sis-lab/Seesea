/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.input.candidates.CandidateWarmup
import org.fcitx.fcitx5.android.input.keyboard.EnglishLatinWidth
import org.fcitx.fcitx5.android.input.learning.LearningEvidenceObserver
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.translation.TranslationPanel
import org.fcitx.fcitx5.android.utils.DraftRecoveryStore
import splitties.bitflags.hasFlag
import timber.log.Timber

/** Applies owned engine output to the routed editor before the view sees the same event. */
internal class EngineInputEvents(
    private val ime: FcitxInputMethodService,
    private val composition: EditorComposition,
    private val undo: EditorUndo,
    private val commits: EditorCommits,
    private val evidence: LearningEvidenceObserver,
    private val hardwareKeys: HardwareKeyForwarder,
    private val translator: () -> TranslationPanel?,
) {
    val englishPrefix = EnglishTapPrefix()
    private val softKeys = SoftKeyEvents(ime)
    private val english get() = ime.isEnglishKeyboardActive()

    // Escape can cause a second native commit after an English switch or contraction.
    private data class Echo(val raw: String, val session: Long, val epoch: Long, val deadline: Long, val switching: Boolean)
    private var echo: Echo? = null

    fun expectEcho(raw: String, epoch: Long, switching: Boolean = false) {
        echo = Echo(raw, ime.inputSessionId, epoch, SystemClock.uptimeMillis() + 600, switching)
    }

    fun panel(preedit: FormattedText) {
        val text = preedit.toString()
        DraftRecoveryStore.update(ime, text, translator() != null || PasswordFieldPolicy.isPassword(ime.currentInputEditorInfo))
        if (text != composition.latestPanelPreedit) translator()?.onKeyboardInput()
        composition.latestPanelPreedit = text
        // A panel may be the only source of preedit for this frame. Ignore stale commit echoes.
        if (text.isEmpty()) {
            if (composition.composing.isEmpty()) PreeditLifecycle.onCompositionApplied("")
        } else if (!composition.commitPreeditGuard.shouldIgnore(text)) {
            composition.extendSeatedRemainderFromPanel(preedit)
            PreeditLifecycle.onCompositionApplied(text)
        }
    }

    fun candidates(words: Array<String>) {
        // Remember only the visible strip for the switch-away negative sample.
        undo.learning.visibleCandidateWords = words.asSequence().filter { it.isNotBlank() }
            .take(VISIBLE_CANDIDATE_WORD_LIMIT).toList()
    }

    private fun normalize(text: String) = if (english) EnglishLatinWidth.normalize(text) else text

    /** A suppressed echo must also be withheld from the input view. */
    fun commit(data: FcitxEvent.CommitStringEvent.Data): Boolean {
        englishPrefix.clear()
        DraftRecoveryStore.clear(ime)
        val text = normalize(data.text)
        val pending = echo
        echo = null
        if (pending != null && pending.session == ime.inputSessionId && pending.epoch == ime.keyDispatchEpoch &&
            (english || pending.switching) && pending.raw == text && SystemClock.uptimeMillis() <= pending.deadline
        ) return false
        val receipt = data.learningReceipt
        evidence.nativeCommit(text, data.cursor, receipt) {
            val candidate = if (receipt.isNullOrEmpty()) text in undo.learning.visibleCandidateWords
                else receipt.size == 4 && receipt[3] == text && receipt[2] == composition.currentSessionCode()
            commits.commit(text, data.cursor, null, nativeCandidate = candidate, fromEngine = true)
        }
        return true
    }

    private fun canProjectEnglish(): Boolean {
        if (ime.languagePolicy.asciiOnly || translator() != null || !composition.editorActive) return false
        val caret = composition.selection.latest
        val span = composition.composing
        return caret.start == caret.end && caret.end >= 0 && (span.isEmpty() || span.end == caret.end)
    }

    fun showPendingEnglishBeforeSwitch() {
        val editor = ime.currentInputConnection ?: return
        if (!english || !canProjectEnglish()) return
        englishPrefix.beforeSwitch(editor, ime.inputSessionId, ime.directEditGeneration, ime.keyDispatchEpoch,
            SystemClock.uptimeMillis(), ime.appliedHostComposition())?.let(composition::showEnglishPrefix)
    }

    fun letter(editor: InputConnection, session: Long, key: FcitxAPI.VirtualLetter) {
        if (english && ime.languagePolicy.selected == KeyboardMode.English && canProjectEnglish()) {
            englishPrefix.tap(editor, session, ime.directEditGeneration, ime.keyDispatchEpoch,
                SystemClock.uptimeMillis(), key.act.single(), ime.appliedHostComposition())?.let(composition::showEnglishPrefix)
        } else {
            englishPrefix.clear()
            CandidateWarmup.onSpellingInput()
        }
    }

    fun preedit(data: FormattedText) {
        Timber.d("client-preedit length=%d", data.toString().length)
        val text = if (english) EnglishLatinWidth.normalize(data) else data
        val editor = ime.currentInputConnection
        val projected = if (english && editor != null && canProjectEnglish() &&
            (text.cursor < 0 || text.cursor == text.length)) {
            englishPrefix.preedit(editor, ime.inputSessionId, ime.directEditGeneration, ime.keyDispatchEpoch,
                SystemClock.uptimeMillis(), text.toString(), ime.appliedHostComposition(),
                switching = ime.keyboardIntent.awaiting(ime.languagePolicy.selected))
        } else {
            englishPrefix.clear()
            null
        }
        if (projected != null) composition.showEnglishPrefix(projected)
        else composition.updateComposingText(text)
    }

    fun key(key: FcitxEvent.KeyEvent.Data) {
        if (key.states.virtual) {
            when (key.sym.sym) {
                FcitxKeyMapping.FcitxKey_BackSpace -> undo.handleBackspaceKey()
                FcitxKeyMapping.FcitxKey_Return -> handleReturnKey()
                FcitxKeyMapping.FcitxKey_Left -> ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
                FcitxKeyMapping.FcitxKey_Right -> ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                else -> if (key.unicode > 0) commitCharacter(key.unicode) else Timber.w("Unhandled virtual key event")
            }
            return
        }
        if (hardwareKeys.consume(key.timestamp)) return
        val code = key.sym.keyCode
        if (code != KeyEvent.KEYCODE_UNKNOWN) {
            softKeys.send(SystemClock.uptimeMillis(), code, key.states.metaState,
                if (key.up) KeyEvent.ACTION_UP else KeyEvent.ACTION_DOWN)
        } else if (!key.up && key.unicode > 0) {
            commitCharacter(key.unicode)
        } else {
            Timber.w("Unhandled Fcitx key event")
        }
    }

    private fun commitCharacter(unicode: Int) = ime.commitText(normalize(Character.toString(unicode)))

    private fun handleReturnKey() {
        // Preserve literal uppercase pinyin before a later Enter can submit the form.
        val pending = composition.composingText.toString()
        if (pending.isNotEmpty()) return ime.commitText(pending)
        ime.currentInputEditorInfo.run {
            val action = imeOptions and EditorInfo.IME_MASK_ACTION
            when {
                inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL -> ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION) -> ime.commitText("\n")
                actionLabel?.isNotEmpty() == true && actionId != EditorInfo.IME_ACTION_UNSPECIFIED ->
                    ime.currentInputConnection.performEditorAction(actionId)
                action == EditorInfo.IME_ACTION_UNSPECIFIED || action == EditorInfo.IME_ACTION_NONE -> ime.commitText("\n")
                else -> ime.currentInputConnection.performEditorAction(action)
            }
        }
    }

    private companion object {
        const val VISIBLE_CANDIDATE_WORD_LIMIT = 24
    }
}
