// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Exact operator names. Bare dayu, xiaoyu, dengyu and initials are too ambiguous. */
internal object MathSymbolSuggestions {
    data class Entry(val reading: String, val name: String, val symbol: String)

    private val names = listOf(
        Entry("da yu hao", "大于号", ">"),
        Entry("xiao yu hao", "小于号", "<"),
        Entry("deng hao", "等号", "="),
        Entry("deng yu hao", "等于号", "="),
        Entry("bu deng hao", "不等号", "≠"),
        Entry("bu deng yu", "不等于", "≠"),
        Entry("bu deng yu hao", "不等于号", "≠"),
        Entry("da yu deng yu", "大于等于", "≥"),
        Entry("da yu deng yu hao", "大于等于号", "≥"),
        Entry("da yu huo deng yu", "大于或等于", "≥"),
        Entry("da yu huo deng yu hao", "大于或等于号", "≥"),
        Entry("xiao yu deng yu", "小于等于", "≤"),
        Entry("xiao yu deng yu hao", "小于等于号", "≤"),
        Entry("xiao yu huo deng yu", "小于或等于", "≤"),
        Entry("xiao yu huo deng yu hao", "小于或等于号", "≤"),
        Entry("yue deng hao", "约等号", "≈"),
        Entry("yue deng yu", "约等于", "≈"),
        Entry("yue deng yu hao", "约等于号", "≈"),
        Entry("jia hao", "加号", "+"),
        Entry("jian hao", "减号", "-"),
        Entry("cheng hao", "乘号", "×"),
        Entry("chu hao", "除号", "÷"),
        Entry("zheng fu hao", "正负号", "±"),
        Entry("bai fen hao", "百分号", "%"),
        Entry("gen hao", "根号", "√"),
    ).associateBy { it.reading.replace(" ", "") }
    private val digits by lazy { names.mapKeys { NineKeyCandidateRules.encodeDigits(it.key) } }

    fun equivalent(word: String, symbol: String): Boolean =
        word == symbol || (word.length == 1 && word[0] in '！'..'～' && CandidateNormalizer.key(word) == symbol)

    fun match(code: String): String? = find(code)?.symbol

    fun find(code: String): Entry? {
        if (code.length !in 6..26) return null
        if (code[0] in '2'..'9') return digits[code]
        val joined = if ('\'' in code || ' ' in code) code.replace("'", "").replace(" ", "") else code
        return names[joined.lowercase()]
    }
}
