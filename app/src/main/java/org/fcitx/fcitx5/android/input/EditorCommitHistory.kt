// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.preedit.CommittedCandidateFilter

/** No previous-word or undo context crosses the editor boundary. */
internal class EditorCommitHistory {
    private val recentCommits = ArrayDeque<String>()

    fun clear() {
        recentCommits.clear()
        CommittedCandidateFilter.clear()
        org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateFilter.clear()
        org.fcitx.fcitx5.android.data.ranking.InstalledCandidateRanker.updatePreviousText(null)
    }

    fun pop() = recentCommits.removeLastOrNull()

    fun discardIfLast(text: String) {
        if (recentCommits.lastOrNull() == text) recentCommits.removeLast()
    }

    fun record(context: Context, payload: String, currentInputEditorInfo: EditorInfo?,
               inputSessionId: Long, directEditGeneration: Long, ic: InputConnection) {
        // Item 1: the strip may still receive one stale candidate frame for this composition.
        // Remember the word that actually reached the editor so the next render can drop it.
        CommittedCandidateFilter.record(payload)
        // G13: the single commit funnel decides whether the strip may offer one emoji chip for
        // the word that just landed (dictionary/learning lookup, 3 s cooldown, password and
        // English suppression). Deciding here, once per commit, keeps a later render from
        // resurrecting a suppressed offer.
        EmojiRecommendation.noteCommitted(
            payload,
            enabled = InputToolPreferences.emojiRecommendEnabled(context),
            passwordField = PasswordFieldPolicy.isPassword(currentInputEditorInfo),
            owner = inputSessionId,
            movement = directEditGeneration,
            allowsLearning = PasswordFieldPolicy.allowsLearning(currentInputEditorInfo),
            connection = ic
        )
        // Adaptive word LM: keep the words the user actually commits so the ranker can nudge the
        // next one (only short Chinese segments are stored; no text leaves the device).
        if (!PasswordFieldPolicy.allowsLearning(currentInputEditorInfo)) {
            clear()
            return
        }
        org.fcitx.fcitx5.android.data.lm.LmCache.noteCommitted(payload)
        org.fcitx.fcitx5.android.data.ranking.InstalledCandidateRanker.updatePreviousText(payload)
        org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateFilter.remember(payload)
        if (payload.isNotBlank()) {
            recentCommits.addLast(payload)
            while (recentCommits.size > 50) recentCommits.removeFirst()
        }
    }
}
