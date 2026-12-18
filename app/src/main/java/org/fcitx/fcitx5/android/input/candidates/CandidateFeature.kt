/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 统一候选数据结构（总纲 4.1 C）：九键与 26 键、以及 P3 的神经 LM 都用这一套字段表达一个候选，
 * 避免每个来源各自拼一份「分数」。
 *
 * 约定：**分越高越靠前**（[CandidateLayers.merge] 按 score 降序，[NineKeyRanking.sortByScore] 同理）。
 * 因此「用户选过」「上下文连贯」「LM 打分高」都是加分项，只有明确要压制的取负值。
 */
internal data class CandidateFeature(
    /** 候选词本身。 */
    val word: String,
    /** 完整拼音或数字编码。 */
    val code: String,
    /** 来源：engine / table / abbrev / phrase / hotword / learning / fuzzy / latin / emoji。 */
    val source: String,
    /** 命中类型：exact / prefix / abbrev / fuzzy / correction。 */
    val matchType: String,
    /** 词频基础分（表内 rank weight、DP 概率、[NineKeyRanking] 的档位合成结果）。 */
    val baseFreqScore: Double,
    /** 个人学习分（[UserCandidateRanker] / [LearningMemory]），0 表示没有学习记录。 */
    val userLearningScore: Double = 0.0,
    /** 上下文分（Bigram / ContextScorer）。 */
    val contextScore: Double = 0.0,
    /** 神经 LM 分，未启用时保持 0.0（D-06：LM 未上线不得暗中参与排序）。 */
    val lmScore: Double = 0.0,
    /** 置信度 0..1；纠错建议靠它决定要不要出 chip。 */
    val confidence: Double = 1.0,
    /** 是否为纠错建议（D-07：只出建议 chip，不静默替换原文）。 */
    val isCorrection: Boolean = false,
    /** 是否为用户明确固定（置顶）。 */
    val isPinned: Boolean = false,
)

/**
 * 把 [CandidateFeature] 的四个分数支柱合成为一个可排序的总分。
 *
 * 权重刻意都是 1.0：各支柱在产生时已经各自带好量纲（学习分 0..2.0、上下分为正、LM 分为对数似然），
 * 再乘一遍系数只会让调参变成黑魔法。真正需要压制的两个特例（固定词、纠错建议）单独处理。
 */
internal object CandidateFeatureScorer {

    /** 用户固定词：必须压过任何自然分，但不至于和 NaN 混在一起。 */
    const val PINNED_BONUS = 1000.0

    /** 纠错建议：永远排在正常候选之后，只在没有正常候选时被选中。 */
    const val CORRECTION_PENALTY = 0.5

    /** 任一支柱不是有限值时按 0 处理，避免一个 NaN 把整条候选条打乱。 */
    private fun sane(value: Double): Double = if (value.isFinite()) value else 0.0

    fun total(feature: CandidateFeature): Double {
        var score = sane(feature.baseFreqScore) +
            sane(feature.userLearningScore) +
            sane(feature.contextScore) +
            sane(feature.lmScore)
        if (feature.isPinned) score += PINNED_BONUS
        if (feature.isCorrection) score -= CORRECTION_PENALTY
        return if (score.isFinite()) score else 0.0
    }

    /** 同词多次命中时取最高分（与 [NineKeyRanking.rank] 的去重口径一致）。 */
    fun best(features: List<CandidateFeature>): Map<String, CandidateFeature> {
        val out = LinkedHashMap<String, CandidateFeature>(features.size)
        for (feature in features) {
            if (feature.word.isBlank()) continue
            val current = out[feature.word]
            if (current == null || total(feature) > total(current)) out[feature.word] = feature
        }
        return out
    }

    /** 总分降序 → 词长升序 → 词字典序，保证结果稳定可复现。 */
    fun rank(features: List<CandidateFeature>): List<CandidateFeature> =
        best(features).values.sortedWith(
            compareByDescending<CandidateFeature> { total(it) }
                .thenBy { it.word.length }
                .thenBy { it.word }
        )
}
