/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 九键「读写双轨」的读侧接线。
 *
 * 提交路径一直是写 [org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker]（`usage.tsv`，
 * 按应用和全局分层，保留累计次数），但九键排序从来不看它——只在自己进程内的
 * `NineKeyUsageHistory` LRU 里找痕迹，重启即丢。结果就是「用过的词还是排不出来」。
 *
 * 本对象把 26 键早就在用的同一个加成（`UserCandidateRanker.boost(word, code)`，0..2.0 加性、
 * 带衰减、走 relatedCodes 前缀族）加到九键的 [NineKeyRanking.Ranked.score] 上，
 * 让两条键盘共享同一份学习结果。
 *
 * 约束：
 * 1. **加性而非重排**：加成加到已有分数上再按 [NineKeyRanking.sortByScore] 重排，与
 *    [NineKeyRanking.rankCandidates] 用同一比较器；来源权重（EXACT 2.0 / PREFIX 1.0 /
 *    ABBREV 0.85 / FUZZY 线性）与长度惩罚仍生效。
 * 2. **精确码不受挤占**：非 EXACT 候选即使加成后也不越过当前最高 EXACT 分数，与
 *    `rerankWithContext` 的 exactMax 保护一致——学习不能让前缀词盖掉精确命中。
 * 3. **零开销退化**：串为空、只有一条候选、或所有加成都是 0 时，返回同一个列表实例。
 * 4. **坏数据吞掉**：加成函数抛异常或返回 NaN/inf 时按 0 处理。
 * 5. **负加成也要生效**（E3）：跳过惩罚是 `-0.5..0` 的负值，和正加成同一条加性通道，
 *    否则「连续跳过的词降权」根本落不到分数上。范围 clamp 到 `-MAX_PENALTY..MAX_BOOST`。
 */
internal object NineKeyLearnedBoost {

    /** 与 `UserCandidateRanker.MAX_BOOST` 对齐：学习加成上限。 */
    const val MAX_BOOST: Double = 2.0

    /** 与 `UserCandidateRanker.MAX_SKIP_PENALTY` 对齐：跳过惩罚下限（取绝对值）。 */
    const val MAX_PENALTY: Double = 0.5

    /**
     * 真机 publish.local P95 到过 64ms：每候选一次 boostOf 都要在 UserCandidateRanker 的锁里
     * 展开前缀族。候选条最多显示 30 条，只给最靠前的一批算加成，可见结果不变，开销从
     * 「候选数 × 前缀族」压回「96 × 前缀族」。
     */
    const val MAX_BOOSTED: Int = 96

    /**
     * @param ranked 已完成来源加权、尚未做上下文重排的候选
     * @param code 当前数字串（学习记录按 code 的前缀族索引，必须是数字串而不是拼音）
     * @param boostOf `(word, code) -> -0.5..2`，生产环境接
     *   `{ w, c -> ranker.boost(w, c) + ranker.skipPenalty(c, w) }`（E3：正加成 + 跳过惩罚）
     */
    fun apply(
        ranked: List<NineKeyRanking.Ranked>,
        code: String,
        boostOf: (String, String) -> Double,
    ): List<NineKeyRanking.Ranked> {
        if (ranked.size <= 1 || code.isBlank()) return ranked
        val digits = code.filter { it in '0'..'9' }
        if (digits.isEmpty()) return ranked
        var exactMax = Double.NEGATIVE_INFINITY
        for (candidate in ranked) {
            if (candidate.source == NineKeyRanking.Source.EXACT && candidate.score > exactMax) {
                exactMax = candidate.score
            }
        }
        val guard = if (exactMax == Double.NEGATIVE_INFINITY) Double.NaN else exactMax
        var changed = false
        val out = ArrayList<NineKeyRanking.Ranked>(ranked.size)
        for ((index, candidate) in ranked.withIndex()) {
            if (index >= MAX_BOOSTED) {
                out += candidate
                continue
            }
            val boost = runCatching { boostOf(candidate.word, digits) }
                .getOrDefault(0.0)
                .takeIf { it.isFinite() && it != 0.0 }
                ?.coerceIn(-MAX_PENALTY, MAX_BOOST)
            if (boost == null) {
                out += candidate
                continue
            }
            changed = true
            // 走统一候选结构：词频分与学习分是两个字段，合成规则只写在 CandidateFeatureScorer 里。
            var score = CandidateFeatureScorer.total(
                CandidateFeature(
                    word = candidate.word,
                    code = digits,
                    source = candidate.source.name.lowercase(),
                    matchType = candidate.source.name.lowercase(),
                    baseFreqScore = candidate.score,
                    userLearningScore = boost,
                )
            )
            // 非精确候选不得越过精确码的最高分（等分也算越过，用 1e-9 让位）。
            if (candidate.source != NineKeyRanking.Source.EXACT && !guard.isNaN() && score >= guard) {
                score = guard - 1e-9
            }
            out += candidate.copy(score = score)
        }
        return if (changed) NineKeyRanking.sortByScore(out) else ranked
    }
}
