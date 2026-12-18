// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Clock-aligned quantity repairs only. Never normalize the numeric value. */
internal object VoiceQuantity {
    private const val nonzero = "一二三四五六七八九两"
    private const val numerals = nonzero + "〇零十百千万亿幺"

    // A short single-digit delay after a waiting verb, only with an explicit
    // duration. Preserve serials, percentages and spoken multi-digit numbers.
    fun durationEcho(text: String, at: Int): Boolean =
        at >= 1 && at + 3 < text.length && text[at] in nonzero && text[at] == text[at + 1] &&
            (text[at - 1] in "等约过再需延" ||
                (at >= 2 && text[at - 2] == '等' && text[at - 1] in "我你他她")) &&
            (text.startsWith("分钟", at + 2) || text.startsWith("小时", at + 2) ||
                text.startsWith("秒钟", at + 2))

    fun startsEcho(text: String, at: Int, times: FloatArray) =
        decimalEcho(text, at, times) || unitEcho(text, at, times) ||
            (durationEcho(text, at) && times[at + 1] - times[at] in .035f..0.085f &&
                times[at + 2] - times[at + 1] in .035f..0.125f)

    // Require a measured quantity and an entire unit, never a free-standing
    // repeated syllable. A digit alone is insufficient evidence.
    private val units = listOf(
        "公里", "公斤", "厘米", "毫米", "千米", "千克", "分钟", "小时", "毫升", "摄氏度",
        "米每秒", "毫秒", "微秒", "千瓦", "毫克", "平方米", "平方公里", "立方米", "英里", "海里",
        "公顷", "公分", "毫安", "兆赫", "欧元", "美元", "日元", "人民币"
    ).groupBy { it.first() }
    private fun unitEcho(text: String, at: Int, times: FloatArray): Boolean {
        if (at < 1 || at + 2 >= text.length || text[at] != text[at + 1] ||
            times[at + 1] - times[at] !in .001f..0.125f ||
            (text[at - 1] !in numerals && !text[at - 1].isDigit())) return false
        // 一千千瓦 may actually mean 1000 kW. Never remove a valid magnitude.
        if (text[at] == '千' && text[at - 1] in nonzero) return false
        return units[text[at]]?.any { text.startsWith(it, at + 1) } == true
    }

    // A clipped digit immediately before 点 plus an independent unit echo in
    // the same measurement. Preserve serial numbers and normally timed digits.
    private fun decimalEcho(text: String, at: Int, times: FloatArray): Boolean =
        at + 6 < text.length && text[at] in nonzero && text[at] == text[at + 1] &&
            text[at + 2] == '点' && text[at + 3] in numerals &&
            (at == 0 || (text[at - 1] !in numerals && !text[at - 1].isDigit())) &&
            times[at + 1] - times[at] in .035f..0.125f &&
            times[at + 2] - times[at + 1] in .035f..0.045f &&
            unitEcho(text, at + 4, times)

    fun clippedHalfHour(text: String, at: Int, frames: FloatArray): Boolean =
        at > 0 && text[at - 1] in numerals && text.startsWith("点半点半", at) &&
            frames[at + 1] - frames[at] in .035f..0.045f &&
            frames[at + 2] - frames[at + 1] in .035f..0.085f &&
            frames[at + 3] - frames[at + 2] in .115f..0.5f

    fun containsNumber(a: Char, b: Char) = a in numerals || b in numerals

    fun duplicatePlace(text: String, at: Int, a: Char, b: Char): Boolean =
        at >= 2 && at + 4 < text.length && text[at + 4] in "元块" &&
            text[at - 2] in nonzero && a in nonzero &&
            ((text[at - 1] == '千' && b == '百') || (text[at - 1] == '百' && b == '十'))
}
