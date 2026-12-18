/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * G50 上下文纠错：只处理「同音字选错」这一类。
 *
 * 拼音输入不带调，`shi` 既能出「是」也能出「事」；引擎按自己的词频排，用户上一条词是
 * 「这件」时第二名「事」才该排第一。这里用打包好的 word-bigram 表给**前两名同音候选**
 * 打分，只在中标的是第二名时返回一次换位，交给候选条显示成 `→X` 的 CORRECTION chip。
 *
 * 三条硬边界（都是为了「绝不静默替换」）：
 * 1. 只有前两名读音完全相同时才工作——不同音说明引擎选的不是同音字，不属于本类问题；
 * 2. bigram 表没有正证据（`≤0` 或 `NaN`）时什么都不做：0 是「没见过这一对」的退避值，
 *    不是概率，拿它当分数会让随机搭配胜出；
 * 3. 返回的只是一个**建议序列**；是否显示 chip、点击后是否上屏都由候选条决定，本对象
 *    不碰 Context、引擎和光标，纯函数，单测直接覆盖。
 *
 * 打分公式 `bigram(prev, cand) + 0.02 * (size - index)`：前一项是上下文证据，后一项是
 * 原顺序的弱先验（名次每靠后一位少 0.02）。先验存在是为了让「bigram 打平」时保持原序，
 * 而不是随便选一个。
 */
internal object ContextCorrection {

    /** 名次先验的步长：刚好够打破 bigram 并列，又压不过真实的上下文差距。 */
    const val ORDER_PRIOR = 0.02

    /** chip 文本前缀：芯片显示 `→X`，点击上屏的是 `X` 本身。 */
    const val CHIP_PREFIX = "\u2192"

    /**
     * 返回纠错后的**前两名**（`[第二名, 第一名]`），不需要纠错时返回空列表。
     *
     * @param preedit 当前拼音 preedit；空白表示没有在组词，直接不工作
     * @param candidates 引擎给的有序候选（第一名在前）
     * @param context 上屏历史；取最后一个非空项作为「前一个词」
     * @param bigram `prev → next` 的关联强度（生产实现是 log10 PMI）：正数才是「比随机更常见」
     *   的正证据，0 表示没见过这一对，负数/NaN 表示无证据或表坏了
     * @param pinyinOf 既有读音工具，默认走 [RemainderCandidateFilter.pinyinOf]；单测可注入
     */
    fun correct(
        preedit: String,
        candidates: List<String>,
        context: List<String>,
        bigram: (String, String) -> Double,
        pinyinOf: (String) -> String? = RemainderCandidateFilter::pinyinOf,
    ): List<String> {
        if (preedit.isBlank()) return emptyList()
        if (candidates.size < 2) return emptyList()
        val first = candidates[0].trim()
        val second = candidates[1].trim()
        // 同一个词出现在前两名不算「选错字」，也避免换位后出现重复项。
        if (first.isEmpty() || second.isEmpty() || first == second) return emptyList()

        // 没有上屏上下文就绝不动：没有前一个词，bigram 无从谈起。
        val previous = context.lastOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (previous.isEmpty()) return emptyList()

        // 同音判定用仓库既有的读音工具，不在这里另写拼音表。
        val firstReading = runCatching { pinyinOf(first) }.getOrNull().orEmpty()
        val secondReading = runCatching { pinyinOf(second) }.getOrNull().orEmpty()
        if (firstReading.isEmpty() || secondReading.isEmpty()) return emptyList()
        if (firstReading != secondReading) return emptyList()

        val scores = DoubleArray(candidates.size) { Double.NEGATIVE_INFINITY }
        for (index in candidates.indices) {
            val word = candidates[index].trim()
            if (word.isEmpty()) return emptyList()
            val evidence = runCatching { bigram(previous, word) }.getOrDefault(Double.NaN)
            // 前两名必须都有正证据；后面的无证据项不能压过有证据的候选，
            // 但也不应让前两名之间已经有依据的建议消失。表异常仍整体拒绝。
            if (!evidence.isFinite()) return emptyList()
            if (evidence <= 0.0) {
                if (index < 2) return emptyList()
                continue
            }
            scores[index] = evidence + ORDER_PRIOR * (candidates.size - index)
        }

        // 并列时保留先到的那一名（`>` 而不是 `>=`），所以同分永远不换位。
        var best = 0
        for (index in 1 until scores.size) {
            if (scores[index] > scores[best]) best = index
        }
        // 只有「当前第 2 名」才是要显示的纠正；第 3 名之后胜出同样不产生 chip。
        if (best != 1) return emptyList()
        return listOf(candidates[1], candidates[0])
    }

    /** chip 的显示文本：`→X`。 */
    fun chipText(word: String): String = CHIP_PREFIX + word

    /** 从 `→X` 取回要上屏的 `X`；不是纠错 chip 时返回 null。 */
    fun wordOfChip(text: String): String? {
        if (text.length <= CHIP_PREFIX.length) return null
        if (!text.startsWith(CHIP_PREFIX)) return null
        return text.substring(CHIP_PREFIX.length)
    }
}
