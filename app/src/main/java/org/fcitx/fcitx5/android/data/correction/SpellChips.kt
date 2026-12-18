// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import org.fcitx.fcitx5.android.data.correction.CorrectionConfidence

/**
 * 二.4 26 键拼写建议接线。
 *
 * [SpellSuggest] 已有「错字 + 单字替换」算法，但此前只被设置页引用，26 键输入路径从不产生
 * 建议。这个对象把它的结果裁成候选栏能直接用的 **单字** chip，并集中定义 26 键的接线门槛：
 *
 * - 只在引擎完全没有候选（preedit 无法映射成合法拼音/词）时触发；
 * - 只收单字替换，整句/多字建议直接丢弃（验收要求候选栏不出现整句）；
 * - 默认只建议：chip 只有被点按才上屏，本对象没有任何自动改字的副作用；
 * - [collect] 是纯函数，不碰 Context / 引擎 / 剪贴板，单测直接覆盖。
 *
 * G6：每个 chip 带上 [CorrectionConfidence] 算出的置信度（1.0 / 0.8 / 0.5），供 UI 显示建议强弱；
 * 置信度低于 [CorrectionConfidence.DEFAULT_THRESHOLD] 的 chip 仍然只提示、不自动替换。
 */
internal object SpellChips {

    /**
     * 候选栏可用的一个替换 chip。
     *
     * [confidence] 来自 [CorrectionConfidence.of]：同音节 1.0、同音不同调 0.8、模糊音 0.5。
     */
    data class Chip(val word: String, val confidence: Double)


    /** 候选栏最多同时给 3 个单字替换（与 [SpellSuggest.MAX_SUGGESTIONS] 对齐）。 */
    const val MAX_CHIPS = 3

    /** 26 键拉丁 preedit 的接线长度区间：太短没有可判定的拼写，太长交给引擎。 */
    const val MIN_LETTERS = 2
    const val MAX_LETTERS = 20

    /**
     * 26 键接线门槛：preedit 是 2–20 个纯字母，且引擎一条候选都没有。
     * 引擎给出候选说明输入已经能映射成合法拼音/词，这时不该再叠加拼写建议。
     */
    fun isEligible(preedit: String, engineCandidates: Int): Boolean {
        val text = preedit.trim()
        return engineCandidates == 0 &&
                text.length in MIN_LETTERS..MAX_LETTERS &&
                text.all { it in 'a'..'z' || it in 'A'..'Z' }
    }

    /**
     * 把 [suggestions] 裁成候选栏可用的替换 chip：
     * 只保留单字、去重、最多 [MAX_CHIPS] 个；关闭或不合格时返回空。
     * 同一替换词以**第一个**出现的建议为准（即置信度最高的那个）。
     *
     * [autocorrect] 是设置页的「自动改字」位：本路径刻意不实现自动改字（二.4 默认仅建议），
     * 两种开关状态返回同一组 chip，真正上屏只发生在用户点按 chip 时；置信度只用于展示强弱。
     */
    @Suppress("UNUSED_PARAMETER")
    fun collect(
        preedit: String,
        engineCandidates: Int,
        enabled: Boolean,
        autocorrect: Boolean,
        suggestions: List<SpellSuggest.Suggestion>,
    ): List<Chip> {
        if (!enabled) return emptyList()
        if (!isEligible(preedit, engineCandidates)) return emptyList()
        val out = LinkedHashMap<String, Chip>(MAX_CHIPS)
        for (suggestion in suggestions) {
            val confidence = CorrectionConfidence.of(suggestion.match)
            for (word in suggestion.suggestions) {
                if (word.isEmpty() || word.codePointCount(0, word.length) != 1) continue
                if (word == suggestion.wrong) continue
                out.putIfAbsent(word, Chip(word, confidence))
                if (out.size >= MAX_CHIPS) return out.values.toList()
            }
        }
        return out.values.toList()
    }

    /**
     * 被标出的错字（如 `nihaoo` 的第二个 `o`），用于 chip 内容描述与长按菜单提示；
     * 没有建议时为空串。
     */
    fun wrongChar(suggestions: List<SpellSuggest.Suggestion>): String =
        suggestions.firstOrNull()?.wrong.orEmpty()
}
