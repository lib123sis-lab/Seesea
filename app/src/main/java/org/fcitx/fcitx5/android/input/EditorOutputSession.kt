/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.cursor.CursorTracker

/** Keeps the host editor and the translation draft separate throughout a voice/translation session. */
internal class EditorOutputSession(
    private val service: FcitxInputMethodService,
    private val selection: CursorTracker,
    private val hostComposition: EditorComposition,
    private val undo: EditorUndo,
    private val revisions: EditorRevisions,
    private val englishPrefix: EnglishTapPrefix,
    private val view: () -> InputView?,
    private val hostConnection: () -> InputConnection?,
    private val routeDraft: (InputConnection?) -> Unit,
) {
    private val inputView get() = view()
    var translator: org.fcitx.fcitx5.android.input.translation.TranslationPanel? = null
        private set
    private var hostStart = -1
    private var hostEnd = -1

    private var liveOutput: LiveEditorOutput? = null

    private fun openLiveOutput(host: android.view.inputmethod.InputConnection, original: String): LiveEditorOutput {
        liveOutput?.abandon()
        val owner = service.inputSessionId
        return LiveEditorOutput(host, selection.latest.start, selection.latest.end, original) {
            owner == service.inputSessionId && host === hostConnection() && service.isInputViewShown &&
                service.currentInputEditorInfo != null && !PasswordFieldPolicy.isPassword(service.currentInputEditorInfo)
        }.also { liveOutput = it }
    }

    internal fun startVoiceOutput(): LiveEditorOutput? {
        val host = hostConnection() ?: return null
        if (translator != null || service.draftComposing() || hostComposition.partial.pending.isNotEmpty() ||
            selection.latest.start != selection.latest.end) return null
        val output = openLiveOutput(host, "")
        if (output.canPreview()) return output
        releaseVoiceOutput(output)
        return null
    }

    internal fun releaseVoiceOutput(output: LiveEditorOutput) {
        if (liveOutput === output) liveOutput = null
    }

    internal fun toggleTranslation() {
        if (translator != null) {
            endTranslation()
            return
        }
        openTranslation()
    }

    internal fun translateClipboardText(text: String): Boolean {
        if (text.isBlank()) {
            android.widget.Toast.makeText(service, R.string.hy_empty, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if (translator == null && !openTranslation()) return false
        val panel = translator ?: return false
        panel.replaceFromClipboard(text)
        return true
    }

    private fun openTranslation(): Boolean {
        val host = hostConnection() ?: return false
        val view = inputView ?: return false
        if (PasswordFieldPolicy.isPassword(service.currentInputEditorInfo) || service.currentInputEditorInfo == null ||
            !service.isInputViewShown) {
            android.widget.Toast.makeText(service, R.string.hy_protected, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        val reading = if (service.draftComposing()) {
            NineKeyLocalCandidates.preedit().orEmpty().ifEmpty {
                PreeditLifecycle.lastShownPreedit.ifEmpty { hostComposition.composingText.toString() }
            }
        } else ""
        // Keep the engine and its candidate indices alive. Only detach the exact composing
        // span we own. No surrounding text deletion and no forced first candidate.
        if (hostComposition.composing.isNotEmpty()) {
            val raw = hostComposition.composingText.toString()
            val anchor = hostComposition.composing.start
            val detached = runCatching {
                TranslationHandoff.ownsSpan(anchor, hostComposition.composing.end, selection.latest.start,
                    selection.latest.end, raw, host.getTextBeforeCursor(raw.length, 0)) &&
                    host === hostConnection() && host.setComposingText("", 1)
            }.getOrDefault(false)
            if (!detached) {
                android.widget.Toast.makeText(service, R.string.hy_change, android.widget.Toast.LENGTH_SHORT).show()
                return false
            }
            selection.resetTo(anchor)
            hostComposition.detachHostSpan()
        }
        hostStart = selection.latest.start
        hostEnd = selection.latest.end
        val selected = if (hostStart != hostEnd) host.getSelectedText(0)?.toString().orEmpty() else ""
        val prefix = hostComposition.partial.pending
        if (reading.isEmpty() && prefix.isEmpty()) changeTranslationRoute()
        else {
            englishPrefix.clear()
            revisions.editorChanged()
            revisions.cursorChanged()
            undo.commitHistory.clear()
            hostComposition.commitPreeditGuard.clear()
        }
        val live = openLiveOutput(host, selected)
        val panel = org.fcitx.fcitx5.android.input.translation.TranslationPanel(
            service, view.translationSlot, view.translationRail, view.translationSpeakers, selected, live, { endTranslation() }
        ) { text ->
            if (!live.finish(text)) {
                android.widget.Toast.makeText(service, R.string.hy_change, android.widget.Toast.LENGTH_SHORT).show()
            }
            endTranslation()
        }
        translator = panel
        view.resizeTranslation()
        routeDraft(panel.connection)
        selection.resetTo(selected.length)
        if (reading.isNotEmpty()) {
            PreeditLifecycle.onCompositionApplied(reading)
            panel.showPreedit(reading)
        } else if (prefix.isNotEmpty()) {
            panel.replaceFromClipboard(prefix)
        }
        return true
    }

    internal fun showTranslationPreedit(text: CharSequence) {
        translator?.showPreedit(text)
    }

    internal fun startTranslationVoice() {
        if (translator != null && service.isInputViewShown && !service.draftComposing()) inputView?.startTranslationVoice()
    }

    internal fun resizeTranslation() {
        inputView?.resizeTranslation()
    }

    internal fun syncDraftSelection(position: Int) {
        if (translator != null && position >= 0) selection.resetTo(position)
    }

    internal fun resetDraft() {
        if (translator == null) return
        // Clearing the draft starts a new composition on the same editor. Invalidate
        // outstanding native results and queued letters, including a claimed burst.
        englishPrefix.clear()
        revisions.editorChanged()
        hostComposition.partial.take()
        revisions.cursorChanged()
        inputView?.clearTranslationKeys()
        hostComposition.resetComposingState()
        hostComposition.resetEnginePreedit("translation-clear", orderedClear = true)
        selection.resetTo(0)
    }

    private fun changeTranslationRoute() {
        englishPrefix.clear()
        revisions.editorChanged()
        undo.commitHistory.clear()
        revisions.cursorChanged()
        hostComposition.partial.take()
        hostComposition.commitPreeditGuard.clear()
        inputView?.clearTranslationKeys()
        hostComposition.resetComposingState()
        hostComposition.resetEnginePreedit("translation-route", orderedClear = true)
    }

    fun endTranslation() {
        val panel = translator ?: return
        val output = liveOutput
        liveOutput = null
        translator = null
        panel.dispose()
        if (output?.touched == true) {
            hostStart = output.cursor
            hostEnd = hostStart
        }
        inputView?.resizeTranslation()
        changeTranslationRoute()
        routeDraft(null)
        selection.resetTo(hostStart, hostEnd)
    }

    fun abandon() {
        liveOutput?.abandon()
        liveOutput = null
        endTranslation()
    }

    fun onSelection(newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int): Boolean {
        liveOutput?.let { output ->
            if (output.selection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) {
                if (translator == null) selection.resetTo(newSelStart, newSelEnd)
                return true
            }
            output.abandon()
            liveOutput = null
        }
        if (translator != null) endTranslation()
        return false
    }
}
