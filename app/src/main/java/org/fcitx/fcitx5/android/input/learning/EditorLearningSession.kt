// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import android.content.Context
import android.os.SystemClock
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.ranking.LearningMemory
import org.fcitx.fcitx5.android.data.ranking.LearningPipeline
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy

/** Tracks selection evidence on the input thread. Workers receive only captured values. */
internal class EditorLearningSession(
    private val applicationContext: Context,
    private val lifecycleScope: CoroutineScope,
    private val editor: () -> EditorInfo?,
    private val currentSessionCode: () -> String
) {
    fun start(packageName: String?) {
        setPackage(packageName)
        lastCommittedWord = null
        lastCommittedCode = null
        lastCommittedAtMs = 0
        lastCommittedLength = 0
        visibleCandidateWords = emptyList()
        switchAwayNoted = false
    }

    fun setPackage(packageName: String?) {
        learningRanker?.setCurrentPackage(packageName)
    }

    /* ---- 三.4: service-side wiring of the four ranking signals -------------------------------- */

    /**
     * 三.4: the process-wide ranker the candidate strip already writes to. [UserCandidateRanker.get]
     * also attaches the three-layer memory, so [UserCandidateRanker.setCurrentPackage] below keeps
     * the per-app bucket in sync with the editor the service is bound to.
     */
    private val learningRanker: UserCandidateRanker? by lazy {
        runCatching { UserCandidateRanker.get(applicationContext) }.getOrNull()
    }

    /**
     * 三.4: the same pipeline the strip uses for its four-signal sampling. Kept next to the ranker
     * because [LearningPipeline.onSwitchAway] already forwards every visible word to
     * [UserCandidateRanker.noteSwitched] and drops the session layer; calling both paths for one
     * switch would double the penalty.
     */
    private val learningPipeline: LearningPipeline? by lazy {
        runCatching {
            LearningPipeline(UserCandidateRanker.get(applicationContext), LearningMemory.get(applicationContext))
        }.getOrNull()
    }

    /** Word and code of the last successful commit, for the "selected then deleted" signal. */
    var lastCommittedWord: String? = null
    var lastCommittedCode: String? = null
    var lastCommittedAtMs: Long = 0L

    /** U5：上一次上字的字符数（码点），长按退格撤回整段用；0 表示没有可撤回的提交。 */
    var lastCommittedLength: Int = 0

    /** Candidate words currently on screen, fed by [FcitxEvent.CandidateListEvent]. */
    var visibleCandidateWords: List<String> = emptyList()

    /** One switch-away per session: the three lifecycle callbacks can all fire for one dismissal. */
    private var switchAwayNoted = false

    fun rememberCommittedForLearning(word: String, code: String) {
        val cleaned = word.trim()
        if (cleaned.isEmpty()) return
        lastCommittedWord = cleaned.takeIf { PasswordFieldPolicy.allowsLearning(editor()) }
        lastCommittedCode = code.trim().takeIf { it.isNotEmpty() && PasswordFieldPolicy.allowsLearning(editor()) }
        lastCommittedAtMs = SystemClock.elapsedRealtime()
        // U5: remember how long the commit was so a long-press backspace can take the whole run back.
        lastCommittedLength = cleaned.codePointCount(0, cleaned.length)
        // A new commit means the user is typing again: a later dismissal is a fresh switch-away.
        switchAwayNoted = false
        // Learning fuzzy pinyin works on the typed code and the accepted word; it is O(words) and
        // touches prefs, so keep it off the input thread.
        val typedCode = code.trim()
        if (typedCode.isNotEmpty() && PasswordFieldPolicy.allowsLearning(editor())) {
            val app = applicationContext
            val policy = CorrectionPolicy.read(app)
            if (policy.automatic && policy.mask != 0) lifecycleScope.launch(Dispatchers.Default) {
                runCatching {
                    val learned = org.fcitx.fcitx5.android.data.ranking.FuzzyPreference.get(app)
                        .observeTyped(typedCode, cleaned)
                    if (learned > 0)
                        org.fcitx.fcitx5.android.input.candidates.FuzzyRecall.observe(app,typedCode,cleaned)
                }
            }
        }
    }

    /**
     * 三.4 DELETED: the word was committed and the user deleted it again within
     * [FcitxInputMethodService.DELETE_AFTER_COMMIT_WINDOW_MS]. One-shot: a following delete without a new commit is a plain
     * backspace and must not penalize the same word twice.
     */
    fun noteDeletedAfterCommitIfRecent() {
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.clearArmed()
        val word = lastCommittedWord ?: return
        val code = lastCommittedCode ?: return
        val committedAt = lastCommittedAtMs
        lastCommittedWord = null
        lastCommittedCode = null
        lastCommittedAtMs = 0L
        lastCommittedLength = 0
        if (!PasswordFieldPolicy.allowsLearning(editor())) return
        if (SystemClock.elapsedRealtime() - committedAt > FcitxInputMethodService.DELETE_AFTER_COMMIT_WINDOW_MS) return
        val pkg = editor()?.packageName
        lifecycleScope.launch(Dispatchers.Default) {
            runCatching { learningRanker?.noteDeletedAfterCommit(word, code, pkg) }
        }
    }

    /**
     * 三.4 SWITCHED: the user left this editor with candidates still visible, so none of them was
     * wanted. The pipeline is preferred because it penalizes each word *and* clears the session
     * layer; the per-word ranker loop is only a fallback for when no pipeline could be built.
     */
    fun noteSwitchAway() {
        if (switchAwayNoted) return
        switchAwayNoted = true
        val words = visibleCandidateWords
        // Read the session state before the lifecycle callbacks clear the composition.
        val code = currentSessionCode().takeIf { it.isNotEmpty() }
        val pkg = editor()?.packageName
        visibleCandidateWords = emptyList()
        lastCommittedWord = null
        lastCommittedCode = null
        lastCommittedAtMs = 0L
        lastCommittedLength = 0
        if (!PasswordFieldPolicy.allowsLearning(editor())) return
        lifecycleScope.launch(Dispatchers.Default) {
            runCatching {
                val ranker = learningRanker ?: return@runCatching
                ranker.setCurrentPackage(pkg)
                val pipeline = learningPipeline
                if (pipeline != null) {
                    pipeline.onSwitchAway(pkg.orEmpty(), code, words)
                } else if (code != null) {
                    words.forEach { ranker.noteSwitched(it, code, pkg) }
                }
            }
        }
    }

}
