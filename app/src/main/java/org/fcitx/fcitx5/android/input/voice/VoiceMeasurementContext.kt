// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Local ASR confusions with both a grammatical cue and a measured quantity. */
internal object VoiceMeasurementContext {
    private const val number = "[0-9零〇一二三四五六七八九十百千万亿两]{1,12}(?:[点.][0-9零一二三四五六七八九]{1,6})?"
    private val stationEcho = Regex("车站长还(?:有|剩)${number}(?:公里|千米|英里)(?!每|/)")
    private val distance = Regex("车长还(?:有|剩)${number}(?:公里|千米|英里|(?<=[百千])米)(?!每|/)")
    private val area = Regex("(快{1,3})递((?:有|占地|面积为)${number})(平{1,2}方米|平方公里|公顷|亩)")
    private val parcel = Regex("(快{2,3})递(?=有${number}(?:公斤|千克|件|箱)|[，。！？]|$)")

    // Return the first unconsumed position. Keep original indices for the token clock.
    fun appendIfMeasured(text: String, at: Int, frames: FloatArray, out: StringBuilder): Int {
        if (at == 0) return at
        if (text[at] == '车' && text[at - 1] == '离' && stationEcho.matchesAt(text, at) &&
            frames[at + 2] - frames[at + 1] in .035f..0.045f) {
            out.append("车站")
            return at + 3
        }
        if (text[at] == '车' && text[at - 1] == '离' && distance.matchesAt(text, at)) {
            out.append("车站")
            return at + 2
        }
        if (text[at] != '快') return at
        val demonstrative = text[at - 1] in "这那"
        val classifier = at >= 2 && text[at - 1] == '个' && text[at - 2] in "这那"
        if (classifier || text.startsWith("收到", at - 2) || text.startsWith("收到了", at - 3)) {
            parcel.matchAt(text, at)?.let { m ->
                if ((1 until m.groupValues[1].length).all { frames[at+it] - frames[at+it-1] in .035f..0.125f }) {
                    out.append("快递")
                    return m.range.last + 1
                }
            }
        }
        if (!demonstrative && !classifier) return at
        val match = area.matchAt(text, at) ?: return at
        if (classifier && !match.groupValues[2].startsWith("占地")) return at
        val copies = match.groupValues[1].length
        if ((1 until copies).any { frames[at + it] - frames[at + it - 1] !in .035f..0.125f }) return at
        val unit = match.groupValues[3]
        val unitStart = match.range.last + 1 - unit.length
        if (unit.startsWith("平平") && frames[unitStart+1] - frames[unitStart] !in .035f..0.125f) return at
        if (classifier && out.lastOrNull() == '个') out.setLength(out.length - 1)
        out.append("块地").append(match.groupValues[2]).append(if (unit.startsWith("平平")) unit.drop(1) else unit)
        val end = match.range.last + 1
        // A second burst at the end of the same quantity can be more widely spaced.
        // Don't consume the start of another word or an isolated repeated unit.
        if (end < text.length && text[end] == text[end - 1] && text[end] in "米亩" &&
            (end + 1 == text.length || text[end + 1] in "，。！？,.!?") &&
            frames[end] - frames[end-1] in .035f..0.165f) return end + 1
        if (copies == 3 && text[end - 1] == '米' && text.startsWith("米米", end) &&
            (end + 2 == text.length || text[end + 2] in "，。！？,.!?") &&
            frames[end] - frames[end - 1] in .035f..0.325f &&
            frames[end + 1] - frames[end] in .035f..0.325f) return end + 2
        return end
    }
}
