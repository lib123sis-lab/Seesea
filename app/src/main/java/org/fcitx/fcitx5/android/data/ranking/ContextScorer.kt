/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import android.content.Context
import org.fcitx.fcitx5.android.data.lm.BigramModel
import org.fcitx.fcitx5.android.data.lm.BigramScorer
import kotlin.math.ln

/**
 * 二.1 上下文打分器：给定上一条文本和候选，输出一个**加成分数**。
 *
 * 数据来源是仓库里已经打包的 bigram 模型（`assets/langmodel/zh-bigram.bin` + `vocab.bin`，
 * 由 [BigramScorer] 暴露 `id/unigram/normalizedBigram`）。本类只做“上下文 -> 分数”的换算，
 * 不负责加载文件、也不改任何排序引擎，因此可以：
 *
 * - **注入**：构造时传入任意 [LanguageModel] 假模型，单测不需要 Android 资源；
 * - **关闭**：把 [enabled] 置 false（设置项开关），[score] 恒为 0、[factor] 恒为 1。
 *
 * 计分公式（与 NineKeyRanking 目前的乘法增益保持同一量级）：
 *
 * ```
 * p     = normalizedBigram(prev, next)   // 未见过的一对为 0
 * bonus = weight * ln(1 + p)             // 封顶 [MAX_BONUS]
 * ```
 *
 * 用 `ln(1+p)` 而不是 `p`，是因为 `normalizedBigram` 是 log 概率的相对平移量，直接相加会让
 * 一个高频搭配压过后面的所有信号；取对数后“有搭配”与“没搭配”的差大约在 0.05~0.2 之间。
 */
class ContextScorer(
    private val model: LanguageModel? = null,
    enabled: Boolean = true,
    weight: Double = DEFAULT_WEIGHT,
) {

    /**
     * 打分器看到的最小语言模型视图。
     *
     * 该接口刻意与 `input.voice.BigramScorer` 字段一一对应但**不直接依赖它**，这样
     * `data/ranking` 的单测可以在纯 JVM 上用假表跑，不必加载 5.6MB 的模型文件。
     */
    interface LanguageModel {
        /** 词在词表里的 id，未登录词返回负数。 */
        fun id(word: String): Int

        /** 一元概率（只用于诊断/后续调参，打分本身不使用）。 */
        fun unigram(id: Int): Float

        /** `logP(next | prev)` 的相对平移量，未见过的一对返回 0。 */
        fun normalizedBigram(previousId: Int, nextId: Int): Float
    }

    /** 设置项：关掉后 [score] 恒为 0，排序行为回到没有上下文信号的那一天。 */
    @Volatile
    var enabled: Boolean = true

    /** 加成权重，越大上下文影响越强；超出 `0..`[MAX_WEIGHT] 会被夹紧。 */
    @Volatile
    var weight: Double = DEFAULT_WEIGHT
        set(value) {
            field = value.coerceIn(0.0, MAX_WEIGHT)
        }

    init {
        // 构造完成后属性初始化器已经跑过，这里再写一次才能真正生效（setter 会夹紧权重）。
        this.enabled = enabled
        this.weight = weight
    }

    /** 一条候选和引擎给出的基线分（越大越靠前）；[rerank] 只调整 [score]，不改 [word]。 */
    data class Scored(val word: String, val score: Double)

    /** 模型是否可用（没加载到 bigram 资源时为 false，此时打分恒为 0）。 */
    val hasModel: Boolean
        get() = model != null

    /**
     * 上一条文本 [previousText] 之后接 [candidate] 的上下文加分，恒在 `0.0..`[MAX_BONUS]。
     *
     * 关闭、没有模型、没有上下文、任一词不在词表、或者这对 bigram 没见过，都返回 0.0——
     * 也就是说调用方可以无条件相加，不需要再判断场景。
     */
    fun score(previousText: String?, candidate: String): Double {
        if (!enabled) return 0.0
        val activeWeight = weight
        if (activeWeight <= 0.0) return 0.0
        val activeModel = model ?: return 0.0
        val previous = contextToken(activeModel, previousText) ?: return 0.0
        val word = candidate.trim()
        if (word.isEmpty()) return 0.0
        val previousId = activeModel.id(previous)
        if (previousId < 0) return 0.0
        val nextId = activeModel.id(word)
        if (nextId < 0) return 0.0
        val probability = activeModel.normalizedBigram(previousId, nextId)
        if (!probability.isFinite() || probability <= 0f) return 0.0
        return (activeWeight * ln(1.0 + probability.toDouble())).coerceIn(0.0, MAX_BONUS)
    }

    /**
     * 乘法形态的系数，恒在 `1.0..`[MAX_FACTOR]。
     *
     * NineKeyRanking.rerankWithContext 现有实现是乘法叠加，接线时直接用这个而不是
     * [score]，避免两套量纲混用。
     */
    fun factor(previousText: String?, candidate: String): Double {
        val bonus = score(previousText, candidate)
        if (bonus <= 0.0) return 1.0
        return (1.0 + bonus).coerceAtMost(MAX_FACTOR)
    }

    /** 一次算一整屏候选的加分，顺序与 [candidates] 一致。 */
    fun scoreAll(previousText: String?, candidates: List<String>): DoubleArray =
        DoubleArray(candidates.size) { index -> score(previousText, candidates[index]) }

    /**
     * 稳定重排 API：给一屏候选乘上各自的上下文系数，返回**同长度**的新列表。
     *
     * 26 键（`HorizontalCandidateComponent.scheduleCorrection`）和九键（`NineKeyRanking`）
     * 都只需要「preedit/上屏历史 + 候选（带基线分）→ 重排后的候选」，所以入口固定成这一对
     * 参数；候选的引擎分由调用方原样带进来，本方法只做乘法，不凭空造分。
     *
     * ## 调用契约（接线方必须依赖的三条）：##
     *
     * 1. **同分保序**：排序稳定，`score` 相同的候选保持传入顺序（用 TimSort，不是
     *    `sortedByDescending` 之外的二次排序）。因此两词分数打平时用户看到的顺序不变。
     * 2. **异常回退原序**：模型缺失、词表查不到、`normalizedBigram` 抛异常（例如资源被裁剪
     *    到一半）、或者整屏没有任何候选吃到加成时，**返回传入的列表本身**（同一个对象），
     *    调用方可以直接 `if (result === input)` 判断“这一帧没动过”。
     * 3. **可关闭**：`enabled == false` 或 `weight <= 0` 时同样恒等返回，设置项一关就回到
     *    没有上下文信号的行为，不需要重建候选列表。
     *
     * 另外约定 `score <= 0` 的候选不乘系数（乘法对 0/负分没有意义，会把“未知分”越乘越小）。
     */
    fun rerank(previousText: String?, candidates: List<Scored>): List<Scored> {
        if (candidates.size <= 1) return candidates
        if (!enabled || weight <= 0.0) return candidates
        val activeModel = model ?: return candidates
        return runCatching { rerankWithModel(activeModel, previousText, candidates) }
            .getOrDefault(candidates)
    }

    /**
     * [rerank] 的字符串版本，给只有候选词、或者候选词 + 引擎分的调用方用。
     *
     * [baseScores] 为 null 时给所有候选同一个基线分 1.0：命中搭配的候选乘上系数后上浮，
     * 一个都没命中时因为排序稳定，结果与传入顺序完全一致（契约 1、2 都成立）。
     *
     * 与 [rerank] 一样守住「没动过就返回同一个对象」：内部重排没有生效时直接返回 [candidates]
     * 本身，调用方可以 `if (result === input)` 判断这一帧不需要重新取下标（九键 / 26 键的候选条
     * 都依赖这个判断，见 `NineKeyRanking.rerankWordsWithContext`）。
     */
    fun rerankWords(
        previousText: String?,
        candidates: List<String>,
        baseScores: List<Double>? = null,
    ): List<String> {
        if (candidates.size <= 1) return candidates
        val scores = if (baseScores != null && baseScores.size == candidates.size) baseScores
        else List(candidates.size) { 1.0 }
        val scored = candidates.indices.map { index -> Scored(candidates[index], scores[index]) }
        val reranked = rerank(previousText, scored)
        // 契约 2：重排没生效时 [rerank] 原样返回入参，这里也要原样返回调用方的 list。
        if (reranked === scored) return candidates
        val words = reranked.map { it.word }
        // 契约 2 续：即便重排走过一遍，只要名次没变就返回入参本身，保证调用方的 === 快路径成立。
        return if (words == candidates) candidates else words
    }

    private fun rerankWithModel(
        activeModel: LanguageModel,
        previousText: String?,
        candidates: List<Scored>,
    ): List<Scored> {
        val context = contextToken(activeModel, previousText) ?: return candidates
        val previousId = activeModel.id(context)
        if (previousId < 0) return candidates
        var changed = false
        val adjusted = ArrayList<Scored>(candidates.size)
        for (candidate in candidates) {
            val factor = factorFor(activeModel, previousId, candidate.word)
            if (factor > 1.0) changed = true
            adjusted.add(
                if (candidate.score > 0.0) Scored(candidate.word, candidate.score * factor)
                else candidate,
            )
        }
        if (!changed) return candidates
        // Stable: equal scores keep the caller's order (contract 1).
        return adjusted.sortedWith(compareByDescending<Scored> { it.score })
    }

    /** 已知上一条词的 id 时的 [factor]，供批量重排复用同一次上下文解析。 */
    private fun factorFor(activeModel: LanguageModel, previousId: Int, candidate: String): Double {
        val word = candidate.trim()
        if (word.isEmpty()) return 1.0
        val nextId = activeModel.id(word)
        if (nextId < 0) return 1.0
        val probability = activeModel.normalizedBigram(previousId, nextId)
        if (!probability.isFinite() || probability <= 0f) return 1.0
        val bonus = (weight * ln(1.0 + probability.toDouble())).coerceIn(0.0, MAX_BONUS)
        return (1.0 + bonus).coerceAtMost(MAX_FACTOR)
    }

    /**
     * 从一条已经上屏的文本里取出真正要和候选配对的“上一个词”。
     *
     * 中文没有空格，提交的可能是“我们今天”这样的整串，所以先整体查词表，查不到再从尾部
     * 截 1..[MAX_CONTEXT_CHARS] 个字符逐个试。末尾的标点先去掉，否则“我们。”永远配不上。
     */
    private fun contextToken(activeModel: LanguageModel, previousText: String?): String? {
        val text = previousText?.trim()?.trimEnd { !it.isLetterOrDigit() }.orEmpty()
        if (text.isEmpty()) return null
        if (activeModel.id(text) >= 0) return text
        val longest = minOf(text.length, MAX_CONTEXT_CHARS)
        for (length in longest downTo 1) {
            val suffix = text.substring(text.length - length)
            if (activeModel.id(suffix) >= 0) return suffix
        }
        return null
    }

    companion object {
        /** 默认权重：一个强搭配大约加 0.05~0.15 分。 */
        const val DEFAULT_WEIGHT = 0.15

        /** 权重上限，防止一次调参把上下文压过用户词频本身。 */
        const val MAX_WEIGHT = 0.5

        /** 单条候选能拿到的最大上下文加分（与 [MAX_FACTOR] 对齐：1 + 0.2 = 1.2）。 */
        const val MAX_BONUS = 0.2

        /** 乘法形态的上限，与 NineKeyRanking 现在的 1.2 上限一致。 */
        const val MAX_FACTOR = 1.2

        /** 从整句里回退找上一个词时，最多回看的字符数。 */
        const val MAX_CONTEXT_CHARS = 8

        /** 显式关闭的打分器（无模型），方便设置项直接返回一个不做事的实例。 */
        fun disabled(): ContextScorer = ContextScorer(model = null, enabled = false)

        fun of(
            model: LanguageModel?,
            enabled: Boolean = true,
            weight: Double = DEFAULT_WEIGHT,
        ): ContextScorer = ContextScorer(model, enabled, weight)
    }
}

/** 把 `input.voice` 里已经加载好的 bigram 模型接进 [ContextScorer.LanguageModel]。 */
internal class BigramScorerLanguageModel(
    private val scorer: BigramScorer,
) : ContextScorer.LanguageModel {
    override fun id(word: String): Int = scorer.id(word)

    override fun unigram(id: Int): Float = scorer.unigram(id)

    override fun normalizedBigram(previousId: Int, nextId: Int): Float =
        scorer.normalizedBigram(previousId, nextId)
}

/**
 * 生产装配入口：加载随包 bigram 资源并包成 [ContextScorer]。
 *
 * 加载失败（老设备、资源被裁剪、离线纠偏包缺失）返回 `null`，调用方保持旧行为即可，不需要
 * 额外判空逻辑。**接线位置**见交付说明：九键 `openBigramModel()` 之后、26 键纠偏入口各一份
 * 实例，不要每次按键都重新 [open]。
 */
object ContextScorerLoader {

    fun open(
        context: Context,
        enabled: Boolean = true,
        weight: Double = ContextScorer.DEFAULT_WEIGHT,
    ): ContextScorer? {
        val model = runCatching { BigramModel.open(context) }.getOrNull() ?: return null
        return ContextScorer(BigramScorerLanguageModel(model), enabled, weight)
    }
}
