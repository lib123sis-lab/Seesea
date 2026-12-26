// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.preedit.CommittedCandidateFilter

/** No previous-word or undo context crosses the editor boundary. */
internal class EditorCommitHistory {
    private class Commit(val text: String, val end: Int)
    private val recentCommits = ArrayDeque<Commit>()

    fun clear() {
        recentCommits.clear()
        CommittedCandidateFilter.clear()
        org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateFilter.clear()
        org.fcitx.fcitx5.android.data.ranking.InstalledCandidateRanker.updatePreviousText(null)
    }

    /** An unverified suffix must not expose an older entry on the next undo press. */
    fun popMatching(caret: Int, beforeCursor: (Int) -> CharSequence?): String? {
        val last = recentCommits.lastOrNull() ?: return null
        if (caret != last.end || beforeCursor(last.text.length)?.toString() != last.text) {
            recentCommits.clear()
            return null
        }
        return recentCommits.removeLast().text
    }

    /** Explicit paste may be undone, but must never feed the word or emoji learners. */
    fun recordPaste(text: String?, start: Int, allowed: Boolean) {
        // The deletion path can verify at most 4096 UTF-16 units. Never undo part of a clip.
        if (!allowed || text.isNullOrEmpty() || text.length > 4096 || start < 0) recentCommits.clear()
        else remember(text, start)
    }

    private fun remember(text: String, start: Int) {
        recentCommits.addLast(Commit(text, start + text.length))
        while (recentCommits.size > 50) recentCommits.removeFirst()
    }

    fun discardIfLast(text: String) {
        if (recentCommits.lastOrNull()?.text == text) recentCommits.removeLast()
    }

    fun record(context: Context, payload: String, start: Int, currentInputEditorInfo: EditorInfo?,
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
        if (payload.isNotBlank() && start >= 0) remember(payload, start)
    }
}
