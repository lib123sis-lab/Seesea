/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

/**
 * S4-2: pure-front-end format candidates for digit runs (date/time/grouped number/amount).
 * No assets, no engine calls; every suggestion is inserted as-is.
 */
internal object CandidateFormatSuggestions {

    enum class Kind { DATE, TIME, GROUPED, AMOUNT }

    data class Suggestion(val text: String, val kind: Kind)

    /** Returns at most [max] non-duplicate suggestions, most specific first. */
    /**
     * @param literalDigits 见 [org.fcitx.fcitx5.android.input.candidates.NineKeyFormatCandidates]：
     *   九键的 digit buffer 是拼音的 T9 编码，不能当数字；只有含 0/1 的串（拼音里不存在这两个
     *   数字键）或数字键盘态才算字面数字。
     */
    fun suggest(input: String, max: Int = 3, literalDigits: Boolean = true): List<Suggestion> {
        if (max <= 0) return emptyList()
        val raw = input.trim()
        if (raw.length < 4 || raw.any { it !in '0'..'9' }) return emptyList()
        if (!literalDigits && raw.none { it == '0' || it == '1' }) return emptyList()
        val out = ArrayList<Suggestion>(3)
        fun add(text: String, kind: Kind) {
            if (out.size < max && text != raw && out.none { it.text == text }) {
                out += Suggestion(text, kind)
            }
        }
        // yyyyMMdd -> yyyy-MM-dd (valid calendar date only)
        if (raw.length == 8) {
            val y = raw.substring(0, 4).toIntOrNull()
            val m = raw.substring(4, 6).toIntOrNull()
            val d = raw.substring(6, 8).toIntOrNull()
            if (y != null && m != null && d != null && validDate(y, m, d)) {
                add("%04d-%02d-%02d".format(y, m, d), Kind.DATE)
            }
        }
        // HHmm -> HH:mm
        if (raw.length == 4) {
            val h = raw.substring(0, 2).toIntOrNull()
            val min = raw.substring(2, 4).toIntOrNull()
            if (h != null && min != null && h in 0..23 && min in 0..59) {
                add("%02d:%02d".format(h, min), Kind.TIME)
            }
        }
        val grouped = group(raw)
        if (grouped != raw) add(grouped, Kind.GROUPED)
        // 金额只对「像金额」的长度给：5–11 位（最大百亿）。17 位的拼音串曾在这里被印成
        // ¥94,363,342,696,645,362，既没用又盖住真候选。
        if (raw.length in 5..11 && raw.first() != '0') {
            add("¥$grouped", Kind.AMOUNT)
        }
        return out
    }

    private fun group(digits: String): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder(digits.length + digits.length / 3)
        val first = digits.length % 3
        if (first > 0) sb.append(digits, 0, first)
        var i = first
        while (i < digits.length) {
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(digits, i, i + 3)
            i += 3
        }
        return sb.toString()
    }

    private fun validDate(year: Int, month: Int, day: Int): Boolean {
        if (year !in 1900..2999 || month !in 1..12 || day < 1) return false
        val days = when (month) {
            2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return day <= days
    }
}
