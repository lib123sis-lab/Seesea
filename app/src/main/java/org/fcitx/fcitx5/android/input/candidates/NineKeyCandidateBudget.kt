/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.perf.MemoryProfile
import org.fcitx.fcitx5.android.data.style.StyleProfileStore

/**
 * #10: cross-source candidate merging for the nine-key strip.
 *
 * The strip is filled from four independent tables (shorthand index, phrases, full pinyin,
 * abbreviation table) plus the DP segmentations; the same word routinely arrives from two or
 * three of them. [Collector] keeps one entry per word, merges the per-source scores with the
 * source weights below (EXACT 2.0 / PREFIX 1.0 / ABBREV 0.85 / FUZZY 0.55), clamps the merged
 * score at [MERGED_SCORE_CAP] (2.5) so a double hit cannot dwarf a cleaner single hit, and keeps
 * the order in which a word first arrived for stable ties.
 *
 * The legacy [Collector.offer] overload only records a plain score; it is kept for callers (and
 * tests) that already merged sources upstream and must behave exactly as before.
 */
internal object NineKeyCandidateBudget {

    /**
     * Hard cap for one published strip.
     *
     * G62: the effective number is the device memory tier's [Tuning.candidateCap]
     * (FULL 30 / BALANCED 24 / LEAN 16), still bounded by the static rule cap
     * [NineKeyCandidateRules.MAX_CANDIDATES] so a tuning mistake can never raise it. Read per
     * collector, because [MemoryProfile] is initialised lazily during `Application.onCreate`
     * and callers may collect before that finishes (the FULL default is safe).
     */
    val LIMIT: Int
        get() = minOf(
            NineKeyCandidateRules.MAX_CANDIDATES,
            MemoryProfile.tuning().candidateCap,
        )

    /** 清单 9：多源合并后的分数上限，避免 EXACT+PREFIX 无限叠加。 */
    const val MERGED_SCORE_CAP = 2.5

    /** Per-source merge weights (list 1). Unknown sources contribute 0. */
    private val SOURCE_WEIGHTS = mapOf(
        NineKeyRanking.Source.EXACT to 2.0,
        NineKeyRanking.Source.PREFIX to 1.0,
        NineKeyRanking.Source.ABBREV to 0.85,
        NineKeyRanking.Source.FUZZY to 0.55,
    )

    /** One merged word: final score, all contributing sources and the strongest one. */
    data class Merged(
        val word: String,
        val score: Double,
        val sources: Set<NineKeyRanking.Source>,
        val bestSource: NineKeyRanking.Source?,
    )

    /**
     * Stable best-score/per-source accumulator.
     *
     * @param limit maximum number of words handed to [ranked]; extra offers are still scored but
     *   dropped at the end so the earlier ordering stays deterministic.
     */
    class Collector(private val limit: Int = LIMIT) {

        private val perSource = HashMap<String, HashMap<NineKeyRanking.Source, Double>>(64)
        private val plainScores = HashMap<String, Double>(64)
        private val firstSeen = ArrayList<String>(64)
        private val seen = HashSet<String>(64)
        private var overflow = false

        /** Merge one candidate from a known source; same word+source keeps its best score. */
        fun offer(word: String, score: Double, source: NineKeyRanking.Source) {
            if (word.isEmpty() || !register(word)) return
            val scores = perSource.getOrPut(word) { HashMap(4) }
            val previous = scores[source]
            if (previous == null || score > previous) scores[source] = score
        }

        /** Legacy plain-score overload: keeps the best score per word, no source weighting. */
        fun offer(word: String, score: Double) {
            if (word.isEmpty() || !register(word)) return
            val previous = plainScores[word]
            if (previous == null || score > previous) plainScores[word] = score
        }

        /** @return true when the word may still be recorded (false past the overflow guard). */
        private fun register(word: String): Boolean {
            if (!seen.add(word)) return true
            if (firstSeen.size >= limit) {
                overflow = true
                // Keep memory bounded on runaway assets, but still allow updates of seen words.
                if (seen.size >= limit * 4) {
                    seen.remove(word)
                    return false
                }
            }
            firstSeen.add(word)
            return true
        }

        private fun mergedScore(word: String): Double {
            val sources = perSource[word]
            if (sources.isNullOrEmpty()) return plainScores[word] ?: 0.0
            return minOf(MERGED_SCORE_CAP, rawScore(word))
        }

        /**
         * 未封顶的多源合成分（T-P2-01「取消 EXACT 分数压平」）。
         *
         * 过去直接用 [MERGED_SCORE_CAP] 后的分数排序：EXACT+PREFIX（3.0）与 EXACT+ABBREV（2.85）
         * 都被压成 2.5，两个都精确命中的词于是在榜单上完全并列，谁先进 [firstSeen] 谁靠前——
         * 高频词被一个先到的低频词挤掉。排序改用未封顶合成分即可恢复真实强弱；对外暴露的
         * `Merged.score` 仍保留封顶值（展示与既有契约不变）。
         */
        private fun rawScore(word: String): Double {
            val sources = perSource[word]
            if (sources.isNullOrEmpty()) return plainScores[word] ?: 0.0
            var sum = 0.0
            for ((source, score) in sources) sum += score * (SOURCE_WEIGHTS[source] ?: 0.0)
            return sum
        }

        private fun bestSource(word: String): NineKeyRanking.Source? =
            perSource[word]?.keys?.maxByOrNull { SOURCE_WEIGHTS[it] ?: 0.0 }

        /** Words ordered by merged score; ties keep the order in which they were first offered. */
        fun ranked(): List<String> = rankedMerged().map { it.word }

        /** Same order as [ranked], with the merged score and contributing sources attached. */
        fun rankedMerged(): List<Merged> {
            // 卡顿整改：排序比较器每次比较都会重算合成分与最强来源，候选上千时是一次真正的
            // O(n log n) × 来源数的热点（真机 publish.local P95 一度 64ms）。先各算一次存表，
            // 排序只读表。
            val rawScores = HashMap<String, Double>(firstSeen.size)
            val bestWeights = HashMap<String, Double>(firstSeen.size)
            firstSeen.forEach { word ->
                // G53：风格画像只做有界微调（|bonus| <= 0.15），画像未成形时为 0，
                // 因此与既有多源合成分排序完全等价。
                rawScores[word] = rawScore(word) + StyleProfileStore.bonus(word)
                bestWeights[word] = bestSource(word)?.let { source -> SOURCE_WEIGHTS[source] ?: 0.0 } ?: 0.0
            }
            val ordered = firstSeen.sortedWith(
                // 先按未封顶的合成分排（压平区间内仍能分出强弱），再按最强来源，最后才是先来后到。
                compareByDescending<String> { rawScores[it] ?: 0.0 }
                    .thenByDescending { bestWeights[it] ?: 0.0 }
            )
            return ordered.take(limit).map { word ->
                Merged(
                    word = word,
                    score = mergedScore(word),
                    sources = perSource[word]?.keys?.toSet().orEmpty(),
                    bestSource = bestSource(word),
                )
            }
        }

        /** Diagnostics/tests: the merged score recorded for [word], or null. */
        fun scoreOf(word: String): Double? = if (word in seen) mergedScore(word) else null

        /** Diagnostics/tests: sources that contributed to [word] (empty for legacy offers). */
        fun sourcesOf(word: String): Set<NineKeyRanking.Source> =
            perSource[word]?.keys?.toSet().orEmpty()

        val size: Int get() = firstSeen.size

        val overflowed: Boolean get() = overflow
    }

    /** Convenience for tests: merge explicitly ordered source lists in one call. */
    fun merge(sources: List<Pair<String, Double>>, limit: Int = LIMIT): List<String> {
        val collector = Collector(limit)
        for ((word, score) in sources) collector.offer(word, score)
        return collector.ranked()
    }

    /**
     * 候选条用的「允许上屏」集合：预算前 [limit] 名 ∪ 所有 EXACT 词。
     *
     * 只取前 [limit] 名会有一次真实的丢词：同一个词从 PREFIX + ABBREV + FUZZY 三处来，
     * 权重和 2.4 > EXACT 的 2.0，于是「三处都沾边」的词能靠合并分挤掉一个纯 EXACT 词；
     * 而键盘是拿这个集合做**成员白名单**再 filter 的，被挤出去的 EXACT 候选是整条消失，
     * 不是掉位。EXACT 永远不能被白名单淘汰，所以这里做并集：排名仍由预算决定，
     * 只是不给 EXACT 设置门槛。
     */
    fun allowedWords(
        ranked: List<NineKeyRanking.Ranked>,
        limit: Int = LIMIT,
    ): Set<String> {
        val collector = Collector(limit)
        for (item in ranked) collector.offer(item.word, item.score, item.source)
        val allowed = LinkedHashSet<String>(collector.size.coerceAtLeast(limit))
        allowed += ranked.filter { it.source == NineKeyRanking.Source.EXACT }.map { it.word }
        allowed += collector.ranked()
        return allowed
    }
}
