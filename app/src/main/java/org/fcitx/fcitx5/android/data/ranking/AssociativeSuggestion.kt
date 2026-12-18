/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

/**
 * Type-aware associative suggestions for the nine-key commit strip (二.5).
 *
 * The keyboard asks this object right after a word is committed: it looks at the previous word's
 * jieba POS (when the table is loaded) and at a few closed word classes, then returns short
 * follow-ups the user is likely to tap: punctuation, emoji, date fragments or spreadsheet
 * formula snippets. Everything is a pure function over the previous word and [JiebaPos]; there
 * is no clock, no I/O and no Android dependency, so tests and the keyboard agree exactly.
 *
 * The suggestion set is deliberately tiny — four types, at most [DEFAULT_LIMIT] rows — because
 * the strip shows them inline next to real candidates.
 */
internal object AssociativeSuggestion {

    enum class Type { PUNCTUATION, EMOJI, DATE, FORMULA }

    data class Suggestion(val type: Type, val text: String)

    const val DEFAULT_LIMIT = 8

    private val DATE_PREFIXES = listOf("今天", "明天", "后天", "昨天", "前天", "今晚", "明早")
    private val DATE_SUFFIXES = listOf("上午", "下午", "晚上", "早上", "中午")

    private val THANKS = setOf("谢谢", "感谢", "多谢", "谢啦")
    private val GREETINGS = setOf("你好", "您好", "再见", "拜拜", "抱歉", "对不起")

    private val OPERATORS = setOf("=", "+", "-", "×", "÷", "等于", "加", "减", "乘", "除")

    private val FORMULAS = listOf("=SUM()", "=A1+B1", "=AVERAGE()", "=IF()")

    private val PUNCTUATION = listOf("，", "。", "？", "！", "：", "、", "～")
    private val EMOJI = listOf("😊", "👍", "🙏", "❤️", "😂")

    /**
     * @param previousWord the word just committed (blank means "nothing to anchor on")
     * @param pos jieba table; [JiebaPos.EMPTY] falls back to closed-class matching
     * @param limit maximum rows returned
     */
    fun suggest(
        previousWord: String,
        pos: JiebaPos = JiebaPos.EMPTY,
        limit: Int = DEFAULT_LIMIT,
    ): List<Suggestion> {
        val word = previousWord.trim()
        if (word.isEmpty() || limit <= 0) return emptyList()
        val tag = pos.posOf(word)
        val out = ArrayList<Suggestion>(limit)

        if (word in OPERATORS || tag == "x") {
            addAll(out, Type.FORMULA, FORMULAS, limit)
            addAll(out, Type.PUNCTUATION, listOf("，", "。"), limit)
            return out
        }

        if (isDateLike(word, tag)) {
            addAll(out, Type.DATE, dateFragments(word), limit)
            addAll(out, Type.PUNCTUATION, listOf("，", "。"), limit)
            return out
        }

        if (word in THANKS || word in GREETINGS) {
            addAll(out, Type.PUNCTUATION, PUNCTUATION.take(3), limit)
            addAll(out, Type.EMOJI, EMOJI.take(3), limit)
            return out
        }

        // Noun-ish words invite a light separator; verbs admit a comma or emoji.
        val punctuation = if (tag?.startsWith("n") == true) listOf("，", "。", "的") else listOf("，", "。")
        addAll(out, Type.PUNCTUATION, punctuation, limit)
        if (tag?.startsWith("v") == true) addAll(out, Type.EMOJI, EMOJI.take(2), limit)
        return out
    }

    private fun isDateLike(word: String, tag: String?): Boolean =
        tag == "t" ||
            word in DATE_PREFIXES ||
            DATE_PREFIXES.any { word.startsWith(it) } ||
            word.endsWith("月") || word.endsWith("号") || word.endsWith("日") ||
            word.firstOrNull()?.let { it == '周' } == true || word.startsWith("星期")

    private fun dateFragments(word: String): List<String> {
        val base = DATE_PREFIXES.firstOrNull { word.startsWith(it) } ?: word
        val out = ArrayList<String>(DATE_SUFFIXES.size + 1)
        DATE_SUFFIXES.forEach { out.add(base + it) }
        out.add("${base}的")
        return out.distinct()
    }

    private fun addAll(
        into: MutableList<Suggestion>,
        type: Type,
        texts: List<String>,
        limit: Int,
    ) {
        for (text in texts) {
            if (into.size >= limit) return
            if (into.any { it.text == text }) continue
            into.add(Suggestion(type, text))
        }
    }
}
