/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import kotlin.math.ln
import kotlin.math.pow
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.data.lm.BigramScorer

/**
 * C 排序与权重（清单 76–110）的纯函数层。
 *
 * 组成：
 * - [Source]：四个来源档位 EXACT（精确数字键）/ PREFIX（数字前缀）/ ABBREV（简拼首字母）/
 *   FUZZY（模糊音）。
 * - [Weights]：所有档位权重集中在此，调整权重时请同时递增 [VERSION]。
 * - [Candidate] → [score]：把调用方给出的 **非负** base score（如表内 rank weight、DP 概率）
 *   合成为最终 base score。
 * - [rank]：去重（同词取最高分）+ 稳定排序（分数降序 → code 长度 → code 字典序 → 词字典序）。
 *
 * 本层不读写资产、不依赖 Android、不持有状态；R1 个人词频（[UserCandidateRanker]）在
 * Lead 接线时叠加，上限仍是 R1 的 2.0。
 *
 * 约定 `baseScore >= 0`（概率/权重语义）。负值会被按 0 处理，避免“精确命中反而降分”。
 */
internal object NineKeyRanking {

    /** 权重/排序语义版本号；改动 [Weights] 或 [rank] 比较器时必须递增（清单 107）。 */
    const val VERSION = 2

    /** 模糊命中允许出现的最小位置（0 基）：前三名不出现模糊结果（清单 80）。 */
    const val FUZZY_TOP_GUARD = 3

    enum class Source {
        /** 候选自身完整拼音编码 == 用户输入的数字串。 */
        EXACT,

        /** 候选编码以输入数字串开头，但多出若干数字位。 */
        PREFIX,

        /** 输入数字串 == 候选音节首字母序列（简拼表命中）。 */
        ABBREV,

        /** 由模糊音变体命中（z/zh、n/l、in/ing 等）。 */
        FUZZY,
    }

    /** 集中可配权重（清单 94/107）。 */
    object Weights {
        /** 精确键命中：base × 2.0（清单 77）。 */
        const val EXACT = 2.0

        /** 前缀命中：每多 1 个数字位再乘 0.9（清单 78）。 */
        const val PREFIX_FACTOR = 0.9

        /** 简拼命中：base × 0.85，确保上限低于完整拼音（清单 79）。 */
        const val ABBREV = 0.85

        /** 模糊音命中：固定 -0.35（清单 80）。 */
        const val FUZZY_PENALTY = -0.35

        /**
         * 常用短语（`ranking/common-phrases.tsv`）在精确命中的基础上再乘的倍率。
         *
         * 九键的真机反馈是 `xihuan` 的「喜欢」排在 异环/紫幻/习惯 之后。同码同来源时
         * 分数只差词表位置，1.5 倍足以把短语提到同档首位，又不会越过更高档的来源
         * （EXACT 永远在前，见 [rank] 的 exactMax 约束）。
         */
        const val PHRASE = 1.5

        /** 左列选中切分 +1.0（清单 3/现有 SELECTED_SEGMENT_BONUS 语义）。 */
        const val SELECTED_SEGMENT = 1.0

        /**
         * 单条候选相对其 base score 的总加成上限：exact 翻倍与选中加分叠加时封顶，
         * 防止“选段 + 精确”双重放大（清单 3）。
         */
        const val MAX_SHARED_BONUS = 2.0
    }

    /**
     * 一条待排序候选。
     *
     * @param code 候选完整拼音编码（数字串）。
     * @param baseScore 调用方算出的非负基础分（如 rank weight / DP 概率）。
     * @param extraDigits 前缀命中时比输入多出的数字位数；非 PREFIX 档忽略。
     * @param selectedSegment 是否来自左列当前选中的切分。
     */
    data class Candidate(
        val word: String,
        val code: String,
        val baseScore: Double,
        val source: Source,
        val extraDigits: Int = 0,
        val selectedSegment: Boolean = false,
    )

    /** 排序结果：保留来源与最终分，展开页/候选条共用同一份（清单 109）。 */
    data class Ranked(
        val word: String,
        val code: String,
        val score: Double,
        val source: Source,
    )

    /** 档位在 base score 上的乘子（FUZZY 为线性惩罚，不适用乘子，返回 1.0）。 */
    fun multiplier(source: Source, extraDigits: Int = 0): Double = when (source) {
        Source.EXACT -> Weights.EXACT
        Source.PREFIX -> Weights.PREFIX_FACTOR.pow(extraDigits.coerceAtLeast(0).toDouble())
        Source.ABBREV -> Weights.ABBREV
        Source.FUZZY -> 1.0
    }

    /**
     * 合成一条候选的最终 base score。
     *
     * `base = max(0, baseScore)`；
     * `weighted = base * multiplier(source)`（FUZZY 为 `base + FUZZY_PENALTY`）；
     * 选中切分时 `(weighted - base) + SELECTED_SEGMENT` 的加成再与 [Weights.MAX_SHARED_BONUS]
     * 取较小值后加回 base。这样 exact 翻倍与选中加分不会叠加爆分。
     */
    fun score(
        baseScore: Double,
        source: Source,
        extraDigits: Int = 0,
        selectedSegment: Boolean = false,
        phrase: Boolean = false,
    ): Double {
        val base = baseScore.coerceAtLeast(0.0)
        var weighted = when (source) {
            Source.EXACT -> base * Weights.EXACT
            Source.PREFIX -> base * multiplier(Source.PREFIX, extraDigits)
            Source.ABBREV -> base * Weights.ABBREV
            Source.FUZZY -> base + Weights.FUZZY_PENALTY
        }
        // 常用短语只在它本来就是精确命中时加成：简拼/前缀的短语不应该翻到整串拼音词前面。
        if (phrase && source == Source.EXACT) weighted *= Weights.PHRASE
        if (!selectedSegment) return weighted
        val bonus = (weighted - base) + Weights.SELECTED_SEGMENT
        return base + bonus.coerceAtMost(Weights.MAX_SHARED_BONUS)
    }

    fun score(candidate: Candidate, phrase: Boolean = false): Double = score(
        baseScore = candidate.baseScore,
        source = candidate.source,
        extraDigits = candidate.extraDigits,
        selectedSegment = candidate.selectedSegment,
        phrase = phrase,
    )

    // ---------------------------------------------------------------------------------------
    // 来源判定（清单 76/78/79/80/72）
    // ---------------------------------------------------------------------------------------

    fun isExact(code: String, digits: String): Boolean =
        digits.isNotEmpty() && code == digits

    fun isPrefix(code: String, digits: String): Boolean =
        digits.isNotEmpty() && code.length > digits.length && code.startsWith(digits)

    fun extraDigits(code: String, digits: String): Int =
        (code.length - digits.length).coerceAtLeast(0)

    /** 简拼只认“输入数字串 == 候选首字母序列”，不接受前缀（清单 79）。 */
    fun isAbbrev(digits: String, initials: String): Boolean =
        digits.isNotEmpty() && digits == initials

    /**
     * 判定一条候选属于哪一档：精确 > 前缀 > 简拼 > 模糊（清单 76/72）。
     * 均不命中返回 null。
     */
    fun sourceOf(
        code: String,
        digits: String,
        initials: String,
        fuzzyMatch: Boolean = false,
    ): Source? = when {
        isExact(code, digits) -> Source.EXACT
        isPrefix(code, digits) -> Source.PREFIX
        isAbbrev(digits, initials) -> Source.ABBREV
        fuzzyMatch -> Source.FUZZY
        else -> null
    }

    /**
     * 便利工厂：按 [sourceOf] 自动标注档位（PREFIX 时自动填 extraDigits）。
     * 未命中任何档位返回 null，调用方直接丢弃。
     */
    fun candidate(
        word: String,
        code: String,
        digits: String,
        initials: String,
        baseScore: Double,
        fuzzyMatch: Boolean = false,
        selectedSegment: Boolean = false,
    ): Candidate? {
        val source = sourceOf(code, digits, initials, fuzzyMatch) ?: return null
        return Candidate(
            word = word,
            code = code,
            baseScore = baseScore,
            source = source,
            extraDigits = if (source == Source.PREFIX) extraDigits(code, digits) else 0,
            selectedSegment = selectedSegment,
        )
    }

    // ---------------------------------------------------------------------------------------
    // 稳定排序（清单 84/110）
    // ---------------------------------------------------------------------------------------

    /**
     * 同词多来源时取最高分（清单 99），随后稳定排序：
     * score 降序 → code 长度升序 → code 字典序 → word 字典序。
     * 完全相同键（同词同 code 同分）保持首次出现顺序（TimSort 稳定）。
     */
    fun rank(
        candidates: List<Candidate>,
        phraseBoost: (String) -> Boolean = NineKeyPhraseBoost::contains,
    ): List<Ranked> {
        if (candidates.isEmpty()) return emptyList()
        val scored = candidates.filter { it.word.isNotBlank() }
            .map { it to score(it, phrase = phraseBoost(it.word)) }
        // 清单 3/77：左列选中切分给的 +1 只能在同档内提权，不能把前缀/简拼抬到精确键之上。
        // 之前所有候选同分时，PREFIX + 选中恰好追平 EXACT（2.0）并靠排序键反超；这里把
        // 非 EXACT 候选的分数压到“最高 EXACT 分”之下，保证精确命中永远第一。
        val exactMax = scored.filter { it.first.source == Source.EXACT }
            .maxOfOrNull { it.second }
        val best = LinkedHashMap<String, Ranked>(candidates.size)
        for ((candidate, raw) in scored) {
            val finalScore = if (exactMax != null && candidate.source != Source.EXACT &&
                candidate.selectedSegment && raw >= exactMax
            ) {
                exactMax - 1e-6
            } else {
                raw
            }
            val ranked = Ranked(
                word = candidate.word,
                code = candidate.code,
                score = finalScore,
                source = candidate.source,
            )
            val previous = best[candidate.word]
            if (previous == null || ranked.score > previous.score) {
                best[candidate.word] = ranked
            }
        }
        val sorted = best.values.sortedWith(ORDER)
        // 清单 80：模糊命中不得进入前三。前三名只从非模糊候选里取；非模糊不足 3 个时，
        // 模糊候选仍然排在其后（不占首位），而不是按分数插到前面。
        val nonFuzzy = sorted.filter { it.source != Source.FUZZY }
        val fuzzy = sorted.filter { it.source == Source.FUZZY }
        val head = nonFuzzy.take(FUZZY_TOP_GUARD)
        val rest = (nonFuzzy.drop(head.size) + fuzzy).sortedWith(ORDER)
        return head + rest
    }

    // ---------------------------------------------------------------------------------------
    // 清单 1：前一词 → 候选的轻度上下文 rerank（乘法，最多 +20%）
    // ---------------------------------------------------------------------------------------

    @Volatile
    private var bigramScorer: BigramScorer? = null

    /** 由键盘在 bigram 模型加载/释放时安装或清空；模型缺失时 rerank 完全 no-op。 */
    fun installBigramScorer(scorer: BigramScorer?) {
        bigramScorer = scorer
    }

    @Volatile
    private var pairBonusProvider: ((String, String) -> Double)? = null

    /**
     * 安装「上一个上屏词 → 当前候选」的提交对加成（26 键用 `LmCache.cache.bonus`，九键现在吃
     * 同一份信号）。返回 0 表示没观察过，rerank 不因此改变任何顺序。传 null 撤销。
     */
    fun installPairBonus(provider: ((String, String) -> Double)?) {
        pairBonusProvider = provider
    }

    /** 所有上下文加成合在一起后的上限：bigram（≤1.2）、预测名次、提交对彼此相乘也不该翻倍。 */
    private const val MAX_CONTEXT_FACTOR = 1.5

    /**
     * 用「上一个上屏词 → 当前候选」的 bigram 对已排好的候选做一次轻度重排：
     * `score *= 1 + 0.15 * ln(1 + normalizedBigram(prev, word))`，系数封顶 1.2，
     * 且非 EXACT 候选不会因此越过当前最高 EXACT 分数（精确码永远在前）。
     *
     * [predictions] 是 `zh_CN.lm.predict` 的下一词列表（S3 注入）。命中名次 r 给
     * `1 + 0.18 * max(0.4, 1 - 0.15r)` 的额外系数，与 bigram 相乘后再受同一个 EXACT 上限约束。
     *
     * `prevWord == null`、没有模型、或前词不在词表时原样返回，保证无模型行为与旧版一致。
     */
    fun rerankWithContext(
        prevWord: String?,
        candidates: List<Ranked>,
        predictions: List<String> = emptyList(),
    ): List<Ranked> {
        if (candidates.isEmpty()) return candidates
        val previous = prevWord?.takeIf { it.isNotBlank() } ?: return candidates
        val bonusOf = pairBonusProvider
        if (predictions.isEmpty() && bigramScorer == null && bonusOf == null) return candidates

        val predictionRanks = if (predictions.isEmpty()) null else HashMap<String, Int>(predictions.size)
            .also { map -> predictions.forEachIndexed { index, word -> map.putIfAbsent(word, index) } }

        var exactMax = Double.NEGATIVE_INFINITY
        for (candidate in candidates) {
            if (candidate.source == Source.EXACT && candidate.score > exactMax) exactMax = candidate.score
        }

        val boosted = candidates.map { candidate ->
            var factor = 1.0
            val rank = predictionRanks?.get(candidate.word)
            if (rank != null) {
                val decay = (1.0 - 0.15 * rank).coerceAtLeast(0.4)
                factor *= 1.0 + 0.18 * decay
            }
            val scorer = bigramScorer
            if (scorer != null) {
                val previousId = scorer.id(previous)
                val wordId = if (previousId >= 0) scorer.id(candidate.word) else -1
                if (previousId >= 0 && wordId >= 0) {
                    val probability = scorer.normalizedBigram(previousId, wordId)
                        .toDouble()
                        .coerceAtLeast(0.0)
                    // 归一化 bigram 是 0 表示未见过；见过的对数概率为负，这里按「越接近 0 越常见」使用。
                    factor *= (1.0 + 0.15 * ln(1.0 + probability)).coerceAtMost(1.2)
                }
            }
            if (bonusOf != null) {
                val committed = bonusOf(previous, candidate.word)
                if (committed > 0.0) {
                    // 提交对加成（CacheLm 口径约 0.15–0.5）折半后参与乘法：它只该在接近平手时
                    // 偏向用户自己的习惯，不该盖过 bigram；整体再受 MAX_CONTEXT_FACTOR 兜底。
                    factor *= 1.0 + 0.5 * committed
                }
            }
            if (factor == 1.0) return@map candidate
            var score = candidate.score * factor.coerceAtMost(MAX_CONTEXT_FACTOR)
            if (candidate.source != Source.EXACT && exactMax > Double.NEGATIVE_INFINITY &&
                score >= exactMax
            ) {
                score = exactMax - 1e-6
            }
            candidate.copy(score = score)
        }
        return sortByScore(boosted)
    }

    // ---------------------------------------------------------------------------------------
    // 二.1：上一条上屏文本 → 最终候选条的上下文重排（复用 26 键的 ContextScorer.rerankWords）
    // ---------------------------------------------------------------------------------------

    /**
     * 二.1: 用上一条上屏文本对**最终候选条序列**做上下文重排。
     *
     * 与 [rerankWithContext] 的分工：那个是 S3 的「前一词 + LM 预测」乘法重排，作用在 [Ranked]
     * 上，其结果随后还要经过 [NineKeyCandidateBudget.rankedMerged]——预算会把 EXACT 候选的分数
     * 统一压到同一个上限（`MERGED_SCORE_CAP`），合并后的顺序实际由 firstSeen 顺序决定。所以真正
     * 决定用户看到哪条候选在前的是本函数：语义与 26 键完全一致，直接复用
     * [ContextScorer.rerankWords]，只做乘法重排，不重新算分。
     *
     * 契约（与 `ContextScorer.rerank` 对齐，接线方可以直接依赖）：
     * 1. `scorer == null`、关闭、`weight <= 0`、前文空白、候选数 <= 1 → **原样返回同一个对象**；
     * 2. **只重排既有候选**：长度或元素集合与传入不一致时原序返回，绝不增删候选；
     * 3. 任何异常、NaN/inf 概率或坏分一律原序返回——候选条渲染不会因为打分器坏掉而阻塞或乱序。
     *
     * [previousText] 由调用方给：九键用最近一次本地上屏词；服务层能拿到更长的「最近上屏文本」时
     * 可以直接传进来（[ContextScorer] 自己会从整句尾部回退取上一个词）。拿不到时传 null 或空串，
     * 行为退化为原序，与没有本功能时完全一致。
     */
    fun rerankWordsWithContext(
        scorer: ContextScorer?,
        previousText: String?,
        words: List<String>,
    ): List<String> {
        if (scorer == null || !scorer.enabled) return words
        if (words.size <= 1 || previousText.isNullOrBlank()) return words
        val reranked = runCatching { scorer.rerankWords(previousText, words) }
            .getOrDefault(words)
        // 契约 2：同长度 + 同一批词，只是换了顺序。
        if (reranked === words || reranked.size != words.size) return words
        if (reranked.toSet() != words.toSet()) return words
        return reranked
    }

    /** Preserve the visible source slots so the final context pass cannot promote fuzzy hits. */
    fun contextualOrder(
        ranked: List<Ranked>, scorer: ContextScorer?, previous: String?,
    ): List<String> {
        val words = ranked.map { it.word }
        if (scorer == null || !scorer.enabled || previous.isNullOrBlank()) return words
        val reordered = rerankWordsWithContext(scorer, previous, words)
        if (reordered == words) return words
        val sources = ranked.associate { it.word to it.source }
        val queues = reordered.groupBy { sources.getValue(it) }.mapValues { it.value.iterator() }
        return ranked.map { queues.getValue(it.source).next() }
    }

    private val ORDER: Comparator<Ranked> = compareByDescending<Ranked> { it.score }
        .thenBy { it.code.length }
        .thenBy { it.code }
        .thenBy { it.word }

    /**
     * 用 [ORDER] 重新排序。给「在 [rankCandidates] 之后又改了分数」的调用方（目前只有
     * [NineKeyLearnedBoost]）用：加成如果不重新排序，就等于没生效。
     *
     * 重排**必须保留 [rank] 的两条不变式**，否则学习加成会把它们绕过去：
     * 1. 模糊候选不得进前三（清单 80）——被学过很多遍的模糊词如果直接按分数排回去，
     *    就会出现「上过 5463，再打 546 时 5463 的模糊词把精确词挤下去」；
     * 2. 非模糊候选之间的相对顺序仍由 [ORDER] 决定。
     */
    fun sortByScore(ranked: List<Ranked>): List<Ranked> {
        if (ranked.size <= 1) return ranked
        val sorted = ranked.sortedWith(ORDER)
        val nonFuzzy = sorted.filter { it.source != Source.FUZZY }
        if (nonFuzzy.size == sorted.size) return sorted
        val head = nonFuzzy.take(FUZZY_TOP_GUARD)
        val rest = (nonFuzzy.drop(head.size) + sorted.filter { it.source == Source.FUZZY })
            .sortedWith(ORDER)
        return head + rest
    }
}
