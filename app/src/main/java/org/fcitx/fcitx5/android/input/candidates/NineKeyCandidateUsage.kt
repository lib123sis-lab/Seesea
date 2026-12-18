/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.correction.UserFrequencyDecay

/**
 * Recently used / most used words per digit run (F1 + F7).
 *
 * `customphrase` frequencies are static asset data and the engine ranks its own candidates, so a
 * local word the user picks again and again still sits wherever the table put it. This keeps a
 * tiny process-wide memory keyed by the digit run that was being typed when a local candidate was
 * accepted, and [NineKeyCandidateRules.candidatesFor] reorders the offered words with
 * [ranking]. Order is `count desc, lastUsed desc`: a word just picked leads even if an older one
 * has a higher count, matching the "recent first" tie-break of modern IMEs.
 *
 * Bounded on purpose: at most [MAX_RUNS] digit runs (LRU) and [MAX_WORDS_PER_RUN] words per run,
 * so the memory is a few KB and cannot grow with typing history. Only local-candidate commits are
 * recorded — engine commits never pass through the keyboard, and the engine learns on its own.
 */
internal class NineKeyUsageHistory(
    private val maxRuns: Int = MAX_RUNS,
    private val maxWordsPerRun: Int = MAX_WORDS_PER_RUN
) {
    private class Run(val words: MutableMap<String, Word> = LinkedHashMap(8))

    /** One accepted word: how often and when it was last picked (monotonic [clock]). */
    private class Word(var count: Int, var lastUsed: Long, var lastUsedWall: Long)

    private val runs = object : LinkedHashMap<String, Run>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Run>): Boolean =
            size > maxRuns
    }
    private var clock = 0L

    /** Remember one accepted [word] for [digits]; the most recent pick wins every tie. */
    fun record(digits: String, word: String) {
        if (digits.isEmpty() || word.isEmpty()) return
        val run = runs.getOrPut(digits) { Run() }
        val stamp = ++clock
        val wall = System.currentTimeMillis()
        val known = run.words[word]
        if (known != null) {
            known.count++
            known.lastUsed = stamp
            known.lastUsedWall = wall
        } else {
            if (run.words.size >= maxWordsPerRun) evictWeakest(run)
            run.words[word] = Word(1, stamp, wall)
        }
    }

    /** Words picked for [digits], best first; empty when that run has never been committed. */
    fun ranking(digits: String): List<String> {
        val run = runs[digits] ?: return emptyList()
        if (run.words.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return run.words.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Word>> {
                    // P9: decayed personal frequency so an old one-off cannot outrank a word the
                    // user keeps picking; the monotonic clock still breaks exact ties.
                    UserFrequencyDecay.effective(
                        it.value.count.toDouble(),
                        it.value.lastUsedWall,
                        now
                    )
                }
                    .thenByDescending { it.value.count }
                    .thenByDescending { it.value.lastUsed }
            )
            .map { it.key }
    }

    /** Number of remembered digit runs (diagnostics/tests). */
    val runCount: Int get() = runs.size

    fun clear() {
        runs.clear()
        clock = 0L
    }

    /** Drop the least used word of [run]; ties go to the one picked longest ago. */
    private fun evictWeakest(run: Run) {
        var victim: String? = null
        var victimCount = Int.MAX_VALUE
        var victimLastUsed = Long.MAX_VALUE
        for ((word, picked) in run.words) {
            if (picked.count < victimCount ||
                (picked.count == victimCount && picked.lastUsed < victimLastUsed)
            ) {
                victim = word
                victimCount = picked.count
                victimLastUsed = picked.lastUsed
            }
        }
        victim?.let { run.words.remove(it) }
    }

    companion object {
        const val MAX_RUNS = 128
        const val MAX_WORDS_PER_RUN = 6
    }
}

/** Process-wide usage memory shared by every nine-key keyboard instance (F1/F7). */
internal object NineKeyUsage {
    private val history = NineKeyUsageHistory()

    /**
     * Bumped whenever the history changes. The keyboard memoises candidate lookups per digit run;
     * folding this single counter into the memo key replaces the old per-key join of the six most
     * recent words (an allocation on every keystroke) and still invalidates correctly when the
     * user commits a word.
     */
    @Volatile
    private var revision: Long = 0L

    fun revision(): Long = revision

    fun record(digits: String, word: String) {
        history.record(digits, word)
        revision++
    }

    fun ranking(digits: String): List<String> = history.ranking(digits)

    fun clear() {
        history.clear()
        revision++
    }
}
