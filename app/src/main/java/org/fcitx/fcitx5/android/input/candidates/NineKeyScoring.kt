/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import kotlin.math.ln

/**
 * Candidate fusion for the nine-key keyboard.
 *
 * `total = segScore + log(weight) + 0.6 * logP_bigram + 0.25 * userFrequency`
 *
 * - `segScore` is the log-probability of the DP syllable segmentation.
 * - `weight` is the candidate's rank weight inside one table entry (1/(rank+1)).
 * - `logP_bigram` is the normalized bigram probability of the candidate after the last committed
 *   word (0 when there is no usable model/context).
 * - `userFrequency` is a 0..1 rank-normalized personal frequency.
 *
 * C 段：来源权重不再以固定扣分的形式叠在 [candidateScore] 里，而是由 [NineKeyRanking] 统一
 * 处理。exact / prefix / abbrev / fuzzy 四类互斥（[NineKeyRanking.sourceOf]），所以模糊音和
 * 简拼不会再同时被扣两次；fuzzy 由 [NineKeyRanking.rank] 挡在前三之外。
 */
internal object NineKeyScoring {

    const val SEGMENT_WEIGHT = 1.0
    const val BIGRAM_WEIGHT = 0.6
    const val USER_WEIGHT = 0.25

    /**
     * 旧版模糊音扣分常量，仅保留给历史测试/诊断引用；[candidateScore] 不再使用它。
     * 新代码请通过 [NineKeyRanking.Source.FUZZY] 表达来源。
     */
    const val FUZZY_PENALTY = NineKeyFuzzy.PENALTY

    private const val MIN_PROBABILITY = 1e-6

    /** One fused candidate with the source that produced it. */
    data class Scored(
        val word: String,
        val rawScore: Double,
        val source: NineKeyRanking.Source,
        val extraDigits: Int = 0,
        val selectedSegment: Boolean = false,
    )

    fun rankWeight(rank: Int): Double = 1.0 / (rank + 1.0)

    fun candidateScore(
        segmentScore: Double,
        rankWeight: Double,
        bigramProbability: Double,
        userFrequency: Double,
    ): Double {
        var score = SEGMENT_WEIGHT * segmentScore
        score += ln(rankWeight.coerceAtLeast(MIN_PROBABILITY))
        if (bigramProbability > 0.0) {
            score += BIGRAM_WEIGHT * ln(bigramProbability.coerceIn(MIN_PROBABILITY, 1.0))
        }
        if (userFrequency > 0.0) {
            score += USER_WEIGHT * userFrequency.coerceIn(0.0, 1.0)
        }
        return score
    }

    /**
     * C 段：把带来源的融合分数交给 [NineKeyRanking] 统一排名。
     *
     * [candidateScore] 输出的是 log 分数（可正可负），而 [NineKeyRanking.score] 以非负的
     * “基础分”为输入；这里整体平移到最小值为 1.0，保持候选之间的相对差不变，再由 ranking
     * 施加 exact/prefix/abbrev/fuzzy 权重和选段 +1。rank() 负责去重、排序和 fuzzy 前三保护。
     */
    fun rankCandidates(scored: List<Scored>): List<NineKeyRanking.Ranked> {
        if (scored.isEmpty()) return emptyList()
        val minimum = scored.minOf { it.rawScore }
        val offset = 1.0 - minimum
        val candidates = scored.map { item ->
            NineKeyRanking.Candidate(
                word = item.word,
                code = "",
                baseScore = item.rawScore + offset,
                source = item.source,
                extraDigits = item.extraDigits,
                selectedSegment = item.selectedSegment,
            )
        }
        return NineKeyRanking.rank(candidates)
    }
}
