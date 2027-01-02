/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.utils.StaleEditGuard

/** Explicit edits and mode handoff. All guards read live service state at dispatch time. */
internal class KeyboardEdits(private val service: FcitxInputMethodService) {
    fun canCommitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix): Boolean = with(service) {
        hostComposition.partial.pending.isEmpty() && hostComposition.partial.written.isEmpty() &&
            editorActive && isInputViewShown && prefix.matchesComposition(hostComposition.latestPanelPreedit) &&
            (appliedHostComposition()?.let(prefix::matchesComposition) ?: true)
    }

    fun commitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix): Boolean = with(service) {
        if (!canCommitVerifiedSentencePrefix(prefix)) return false
        val connection = currentInputConnection ?: return false
        val caret = selection.latest
        if (caret.start < 0 || caret.start != caret.end) return false
        val composition = appliedHostComposition()
        if (composition != null) {
            val editorStillComposing = runCatching {
                connection.getTextBeforeCursor(composition.length, 0)?.toString() == composition
            }.getOrDefault(false)
            if (!editorStillComposing) return false
        }
        val remainder = prefix.planFor(hostComposition.latestPanelPreedit)
        val output = org.fcitx.fcitx5.android.input.candidates.NineKeyScript.output(this, prefix.text)
        commits.commit(output, cursor = -1, arithmeticToken = null, verifiedRemainder = remainder)
        return true
    }

    /** Drop the engine's composition before committing text selected from the local keyboard. */
    fun commitLocalCandidate(text: String, remainingDigits: String? = null): Unit = with(service) {
        val owner = inputSessionId
        val movement = directEditGeneration
        val connection = currentInputConnection ?: return
        fun stillOwnsEditor() = StaleEditGuard.allows(
            owner, inputSessionId, connection, currentInputConnection,
            movement, directEditGeneration, true
        )
        postFcitxJob {
            if (!stillOwnsEditor()) return@postFcitxJob
            reset()
            lifecycleScope.launch {
                if (!stillOwnsEditor()) return@launch
                if (remainingDigits == null) commitDirectText(text)
                else commits.commit(text, -1, null, localRemainder = remainingDigits)
            }
        }
    }

    /** Keep the Latin word as typed. A late native commit must not reset the restored pinyin. */
    fun finishEnglishForSwitch(switchEpoch: Long): String? = with(service) {
        if (!isEnglishKeyboardActive()) return null
        val word = appliedHostComposition()?.takeIf { it.isNotEmpty() } ?: return null
        // Short fallback for native notifications outside the synchronous engine call.
        engineEvents.expectEcho(word, switchEpoch, switching = true)
        finishComposing()
        hostComposition.latestPanelPreedit = ""
        // An immediate tap on the new layout may already have its own local spelling.
        if (keyDispatchEpoch == switchEpoch) inputView?.clearModeSpelling()
        return word
    }

    fun prepareModeReplay(): Unit = with(service) {
        hostComposition.commitPreeditGuard.clear()
        PreeditLifecycle.clearEcho()
    }

    fun commitEnglishContraction(raw: String, text: String): Unit = with(service) {
        if (raw != appliedHostComposition() || !isEnglishKeyboardActive()) return
        commitWholeReading(text)
        engineEvents.expectEcho(raw, keyDispatchEpoch)
        discardEngineComposition("english-contraction")
    }

    /** Only the already selected prefix belongs to the document. The controller owns the rest. */
    fun detachModeSpelling(): Unit = with(service) {
        flushPendingPartialText("keyboard-switch")
        if (hostComposition.composing.isNotEmpty()) currentInputConnection?.let { ic ->
            selection.predict(hostComposition.composing.start)
            hostComposition.closeHostComposition(ic)
        }
        hostComposition.latestPanelPreedit = ""
        hostComposition.forgetRemainder()
        hostComposition.resetComposingState()
        PreeditLifecycle.onCompositionClosed()
        inputView?.clearModeSpelling()
    }

}
