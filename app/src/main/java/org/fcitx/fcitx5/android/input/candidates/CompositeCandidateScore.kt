/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 26 键候选条的组合打分（m05700 符号统一）。
 *
 * 全链路只有一个约定：**分越高越靠前**。这由三处一起保证——
 * 1. [CandidateLayers.merge] 用 `thenByDescending { score }`；
 * 2. [org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker] 的罚分为负
 *    （`RARE_PENALTY = -5.0`）、加分为正（`PHRASE_BONUS = 0.22`）；
 * 3. 本对象把四项本地修正合进 [org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker]
 *    的基准分，所有常数都按“加分写正、罚分写负”书写。
 *
 * 历史遗留：这四项曾经按“罚分”语义（低分优先）直接加减，与 1、2 的高分优先相反，
 * 于是连贯的词被扣分、读音不匹配的词被加分、单字被压到多字词后面。这里统一改正，
 * 并把常数搬到 `input/candidates` 以便金线外再做纯 JVM 单测（见 `CompositeCandidateScoreTest`）。
 */
internal object CompositeCandidateScore {

    /** 字二元连贯度每 1.0 分给的加成；只在 preedit 够长、候选够长时生效。 */
    const val COHERENCE_WEIGHT = 0.12

    /** preedit 至少这么长才用连贯度（短串的二元统计噪声太大）。 */
    const val COHERENCE_MIN_PREEDIT = 4

    /** 候选至少这么长才用连贯度（单字没有字对）。 */
    const val COHERENCE_MIN_TEXT = 2

    /** 读音比输入多音节的候选往后退的罚分（`he` 下的「合肥/河北」）。 */
    const val EXACT_READING_MISS_PENALTY = 0.6

    /** 单音节输入时把单字前移（`he` → 和/河/喝）。 */
    const val SINGLE_SYLLABLE_CHAR_BONUS = 1.2

    /** 单音节输入时把多字词后移。 */
    const val SINGLE_SYLLABLE_WORD_PENALTY = 0.6

    /**
     * 把基准分与四项本地修正合成最终分。
     *
     * @param base 排序器给出的基准分（高分为优；排序器未安装时为 0）
     * @param preeditLength 当前 preedit 的字符数
     * @param textLength 候选文本的字符数
     * @param coherence 字二元连贯度，0..1；无表时为 0
     * @param adaptiveBonus 上一个已上屏词到本候选的缓存加成，≥0；无缓存时为 0
     * @param exactReading 读音是否与输入完全一致；`null` 表示当前 preedit 不是纯字母，不参与判断
     * @param singleSyllableInput 当前输入是否为一个完整音节
     * @return 有限的双精度分；任何非有限输入都被吞掉，永不返回 NaN
     */
    fun compose(
        base: Double,
        preeditLength: Int,
        textLength: Int,
        coherence: Double,
        adaptiveBonus: Double,
        exactReading: Boolean?,
        singleSyllableInput: Boolean,
    ): Double {
        var total = if (base.isFinite()) base else 0.0

        if (preeditLength >= COHERENCE_MIN_PREEDIT && textLength >= COHERENCE_MIN_TEXT &&
            coherence.isFinite() && coherence > 0.0
        ) {
            total += COHERENCE_WEIGHT * coherence.coerceAtMost(1.0)
        }

        if (adaptiveBonus.isFinite() && adaptiveBonus > 0.0) total += adaptiveBonus

        if (exactReading == false) total -= EXACT_READING_MISS_PENALTY

        // 单键先给字：只奖励「读音确实对得上这个键」的单字。旧实现（26 键）用
        // exactReadingOf(text) 做前提；漏掉这个前提时，读音不对的单字会拿 +1.2 再被
        // 读音不匹配的 -0.6 抵消成 +0.6，反而压过读音正确的多字词（he 下的 合/喝 被 颌 之类挤下去）。
        // 多字词仍然照扣：单音节输入下冒出多字词本身就是猜测。
        if (singleSyllableInput) {
            total += when {
                textLength == 1 -> if (exactReading == true) SINGLE_SYLLABLE_CHAR_BONUS else 0.0
                textLength > 1 -> -SINGLE_SYLLABLE_WORD_PENALTY
                else -> 0.0
            }
        }

        return if (total.isFinite()) total else 0.0
    }
}
