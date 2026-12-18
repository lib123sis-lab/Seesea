// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Only inspect one decoder hypothesis. Never rewrite earlier dictation or editor content. */
internal object VoiceRepeatGuard {
    private const val FRAME_SECONDS = 0.045f
    private val emphaticWords = setOf("真的", "非常", "特别", "一定", "千万", "加油", "喜欢", "可以", "研究")

    private fun repeatedPair(text: String, at: Int): Boolean =
        at + 3 < text.length && text[at] != text[at + 1] &&
            text[at] == text[at + 2] && text[at + 1] == text[at + 3]

    // Two consecutive one-frame transitions followed by normal speech. The first
    // copy was emitted in ~80 ms. Preserve real pauses and intentional emphasis.
    private fun clippedPair(text: String, at: Int, frames: FloatArray): Boolean {
        if (!repeatedPair(text, at) ||
            frames[at + 1] - frames[at] !in .035f..FRAME_SECONDS ||
            frames[at + 2] - frames[at + 1] !in .035f..FRAME_SECONDS ||
            frames[at + 3] - frames[at + 2] !in 0.115f..0.325f) return false
        val a = text[at]
        val b = text[at + 1]
        if (a !in '一'..'鿿' || b !in '一'..'鿿') return false
        if (VoiceQuantity.containsNumber(a, b)) return VoiceQuantity.duplicatePlace(text, at, a, b)
        return eligible(a) && text.substring(at, at + 2) !in emphaticWords
    }

    private val verbs = setOf("见面", "出发", "到达", "集合", "开始", "结束", "开会", "通知", "确认", "转发")
    private val retryVerbs = listOf("告诉你", "告诉我", "回复你", "联系", "通知你")
    private val calendarDays = setOf("今天", "明天", "昨天", "后天", "前天")

    private fun contextEcho(text: String, at: Int, frames: FloatArray): Boolean {
        if (at < 1 || at + 2 >= text.length || text[at] != text[at + 1]) return false
        val interval = frames[at + 1] - frames[at]
        return when (text[at]) {
            '再' -> interval in .035f..0.125f && at >= 2 &&
                (text.substring(at - 2, at) in calendarDays ||
                    text.startsWith("们", at - 1) && retryVerbs.any { text.startsWith(it, at + 2) })
            '在' -> text[at - 1] == '正' && interval in .035f..0.125f &&
                text[at + 2] in "工检开写进审处准发修"
            '站' -> text[at - 1] == '车' && interval in .035f..0.085f &&
                text[at + 2] in "还有附旁前后离"
            '放' -> text.startsWith("在", at + 2) && interval in .035f..0.125f &&
                text.lastIndexOf('把', at) in maxOf(0, at - 6)..at
            '车' -> text[at - 1] == '查' && text[at + 2] == '票' && interval in .035f..0.165f
            '天' -> text.substring(at - 1, at + 1) in calendarDays &&
                text[at + 2] in "在去到从把的" && interval in .035f..0.085f
            else -> false
        }
    }

    // A dense burst may span two real syllables (车站 + 站长, 妈妈).
    // Require a one-frame echo and no pause anywhere in the run.
    private fun doubledBoundary(text: String, at: Int, frames: FloatArray): Int {
        val c = text[at]
        if (c !in "爸妈爷奶哥姐弟妹站" || at + 2 >= text.length ||
            text[at + 1] != c || text[at + 2] != c || text.getOrNull(at - 1) == c) return at
        var end = at + 1
        var clipped = false
        while (end < text.length && text[end] == c) {
            val delta = frames[end] - frames[end - 1]
            if (delta !in .035f..0.325f) return at
            if (delta <= FRAME_SECONDS) clipped = true
            end++
        }
        if (!clipped || (c == '站' && (text.getOrNull(at - 1) != '车' ||
                !text.startsWith("长", end)))) return at
        return end
    }

    private const val counters = "件箱份本杯张袋套瓶辆台包次"
    private val closedWords = setOf("门口", "路口", "出口", "入口", "窗口", "出发", "到达", "出站", "进站")
    private val measuredEnd = Regex("[0-9一二三四五六七八九十百千万两](?:平方公里|平方米|立方米|公里|厘米|毫米|公斤|分钟|小时|美元)$")

    // Delayed final emissions after a compressed word. Never infer serial length.
    private fun terminalCopies(s: String, t: FloatArray): Int {
        val last = s.lastIndex
        if (last < 2 || s[last] != s[last - 1]) return 0
        val triple = s[last - 2] == s[last]
        val first = last - if (triple) 2 else 1
        if (first < 1 || s[first - 1] == s[first]) return 0
        val lead = t[first] - t[first - 1]
        val delay = t[first + 1] - t[first]
        if (triple && s[first] in "爸妈爷奶哥姐弟妹" && delay in .035f..0.085f &&
            t[last] - t[last - 1] in .2f..0.325f) return 1
        if (!triple && s.startsWith("有点", first - 2) && s[first] in "远近高低大小长短冷热" &&
            lead in .035f..0.205f && delay in .235f..0.325f) return 1
        if (lead !in .035f..0.165f || delay !in .115f..0.325f) return 0
        if (measuredEnd.containsMatchIn(s.substring(maxOf(0, first - 4), first + 1))) {
            if (!triple) return 1
            return if (t[last] - t[last - 1] in .035f..0.325f) 2 else 0
        }
        if (triple || delay < .235f || paired(s, last)) return 0
        val word = s.substring(first - 1, first + 1)
        val count = word[0] in "一二三四五六七八九两" && word[1] in counters
        val adjective = word[1] in "远近高低大小长短冷热" &&
            word[0] in "很挺太较"
        return if (word in closedWords || count || adjective) 1 else 0
    }

    private val luggageVerbs = listOf("检查", "托运", "整理", "收拾", "寄存", "领取", "搬运")
    private fun clippedObject(s: String, i: Int, t: FloatArray): Int {
        if (i >= 2 && s.startsWith("行行", i) && luggageVerbs.any { s.startsWith(it, i - 2) }) {
            val copies = if (s.startsWith("行行行", i)) 2 else 1
            if (s.startsWith("行李", i + copies) &&
                (i..i + copies).all { t[it + 1] - t[it] in .035f..0.125f }) return copies
        }
        if (i == 0 || i + 2 >= s.length || s[i] != '两' || s[i - 1] !in "有剩买拿需共要" ||
            t[i + 1] - t[i] !in .035f..0.045f) return 0
        if (s[i + 1] == '两' && s[i + 2] in counters && i + 3 == s.length &&
            t[i + 2] - t[i + 1] in .115f..0.405f) return 1
        return if (i + 4 == s.length && s[i + 1] in counters && repeatedPair(s, i) &&
            t[i + 2] - t[i + 1] in .035f..0.085f && t[i + 3] - t[i + 2] in .115f..0.325f) 2 else 0
    }

    fun clean(text: String, tokens: Array<String>, times: FloatArray): String {
        // A clipped opening word echoed at frame zero need not also have an AA pair.
        val openingEcho = text.length >= 5 && text[0] != text[1] && text[0] == text[2] &&
            text[1] == text[3] && ((eligible(text[0]) && eligible(text[1])) || text.take(2) in calendarDays ||
                (text[4] == '员' && text.take(2) in setOf("快递", "快送", "客服", "配送"))) &&
            text.take(2) !in emphaticWords
        if (!openingEcho && "离车长" !in text && "离车站长" !in text && "快递" !in text && (1 until text.length).none {
                (text[it] == text[it - 1] && (eligible(text[it]) || text[it] in "爸妈爷奶哥姐弟妹" || text[it] in expressive || text[it] in "千两")) ||
                    (text[it] == text[it - 1] && (text[it] == '天' || VoiceQuantity.durationEcho(text, it - 1))) ||
                    repeatedPair(text, it - 1)
            }) return text
        val frames = VoiceTokenClock.align(text, tokens, times) ?: return cleanUntimed(text)
        // The streaming decoder can emit a second copy at the very first two frames.
        val start = if (openingEcho && frames[1] <= FRAME_SECONDS && frames[2] >= .20f) 2 else 0
        val spoken = text.trimEnd { it in "，。！？,.!?" }
        val copies = terminalCopies(spoken, frames)
        if (copies == 0) return cleanAligned(text, frames, start)
        return cleanAligned(spoken.dropLast(copies), frames, start) + text.substring(spoken.length)
    }

    private fun cleanAligned(text: String, frames: FloatArray, start: Int): String {
        return buildString(text.length) {
            var i = start
            var burstEnd = -1
            var burstPairs = 0
            while (i < text.length) {
                if (text[i] in "两行") i += clippedObject(text, i, frames)
                val boundary = doubledBoundary(text, i, frames)
                if (boundary > i) {
                    append(text, i, i + 2)
                    i = boundary
                    continue
                }
                if (text[i] == '车' || text[i] == '快') {
                    val next = VoiceMeasurementContext.appendIfMeasured(text, i, frames, this)
                    if (next > i) {
                        i = next
                        continue
                    }
                }
                if (clippedPair(text, i, frames) || VoiceQuantity.clippedHalfHour(text, i, frames)) i += 2
                if (i >= 1 && text[i] == '天' && text.substring(i - 1, i + 1) in calendarDays &&
                    text.startsWith("天天在", i) && retryVerbs.any { text.startsWith(it, i + 3) } &&
                    frames[i + 1] - frames[i] in .035f..0.165f && frames[i + 2] - frames[i + 1] in .035f..0.205f) {
                    append("天再")
                    i += 3
                    continue
                }
                if (VoiceQuantity.startsEcho(text, i, frames) || contextEcho(text, i, frames)) i++
                val c = text[i]
                append(c)
                i++
                // An expressive syllable may legitimately repeat. Only constrain
                // sustained decoder saturation, keeping up to three emphatic copies.
                if (c in expressive) {
                    val first = i - 1
                    var end = i
                    var dense = 0
                    // A few skipped frames can split one saturated burst into
                    // several runs. Keep ordinary, evenly spaced laughter intact.
                    while (end < text.length && text[end] == c) {
                        val gap = frames[end] - frames[end - 1]
                        if (gap !in .001f..0.125f) break
                        if (gap <= FRAME_SECONDS) dense++
                        end++
                    }
                    val count = end - first
                    var keep = count
                    if (dense >= 5 && dense * 2 >= count - 1) {
                        // Count up to two preceding syllables as emphasis, but
                        // never join runs across a real pause.
                        keep = 3
                        var prev = first - 1
                        while (keep > 1 && prev >= 0 && text[prev] == c &&
                            frames[prev + 1] - frames[prev] in .001f..0.245f) {
                            keep--
                            prev--
                        }
                    }
                    append(text, first + 1, first + keep)
                    i = end
                    continue
                }
                if (!eligible(c)) continue
                val first = i - 1
                // A triple followed by another repeated syllable is stronger evidence
                // than one short pair. Allow one delayed echo at the end of that burst.
                // Adjacent repeated syllables followed by a clipped start of
                // a common verb. Require a triple in the preceding decoder burst.
                if (burstEnd > 0 && first - burstEnd in 0..2 && first + 2 < text.length &&
                    text[i] == c && text.substring(i, i + 2) in verbs &&
                    frames[i] - frames[first] in .035f..0.125f) {
                    i++
                    continue
                }
                val delayedEcho = first == burstEnd && burstPairs == 1
                val gap = if (delayedEcho) .205f else .085f
                while (i < text.length && text[i] == c &&
                    frames[i] - frames[i - 1] <= gap) i++
                if (i == first + 1) continue
                if (i >= first + 3 && deliberate(text, first)) {
                    append(text, first + 1, i)
                    continue
                }
                if (i >= first + 3) {
                    burstEnd = i
                    burstPairs = 0
                } else if ((!delayedEcho && first != burstEnd && frames[i - 1] - frames[first] > FRAME_SECONDS) ||
                    (first != burstEnd && paired(text, first + 1))) {
                    append(c)
                } else if (first == burstEnd) {
                    burstPairs++
                    burstEnd = i
                }
            }
        }
    }

    // Adjacent pairs with aligned clocks can be ordinary reduplication (清清楚楚).
    private fun paired(s: String, i: Int): Boolean {
        if (s.getOrNull(i - 2) == s[i] || s.getOrNull(i + 1) == s[i]) return false
        return (i >= 3 && s[i - 3] == s[i - 2] && s.getOrNull(i - 4) != s[i - 2]) ||
            (i + 2 < s.length && s[i + 1] == s[i + 2] && s.getOrNull(i + 3) != s[i + 1])
    }

    private const val expressive = "好哈呵嘿嘻嗯啊哦哎哇啦呀"
    private val intentional = setOf("不不不", "对对对", "是是是", "行行行", "走走走", "来来来", "别别别", "快快快")
    private fun deliberate(text: String, first: Int) =
        first + 3 <= text.length && text.substring(first, first + 3) in intentional

    private fun eligible(c: Char) = c in '一'..'鿿' &&
        c !in "零〇一二三四五六七八九十百千万亿两幺哈呵嘿嘻嗯啊哦哎哇喂咚啦呀爸妈爷奶哥姐弟妹宝看想试等谢慢快人天常好明刚"

    // Keep uncertain edits local to one clause. Do not collapse an unrelated AABB
    // or a deliberate repeat elsewhere in a long or mixed-language transcript.
    private val clause = Regex("[一-鿿]{14,}")
    private fun cleanUntimed(text: String): String {
        if (text.length < 14) return text
        return clause.replace(text) { match ->
            val s = match.value
            buildString(s.length) {
                var i = 0
                var burstEnd = 0
                var inBurst = false
                while (i < s.length) {
                    val first = i
                    val c = s[i++]
                    while (i < s.length && s[i] == c) i++
                    val n = i - first
                    if (n >= 3 && first >= burstEnd && eligible(c) && !deliberate(s, first)) {
                        burstEnd = findBurstEnd(s, first)
                    }
                    val naturalPair = n == 2 && !inBurst && paired(s, first + 1)
                    if (first >= burstEnd || !eligible(c) || naturalPair ||
                        (n >= 3 && deliberate(s, first))) append(s, first, i) else append(c)
                    inBurst = first < burstEnd && eligible(c) && (n >= 3 || (inBurst && n == 2))
                }
            }
        }
    }

    // Anchor on a triple and bound the scan, even when the decoder omitted
    // punctuation in a long sentence. Don't pool distant, unrelated repeats.
    private fun findBurstEnd(text: String, start: Int): Int {
        val repeats = mutableSetOf<Char>()
        val triples = mutableSetOf<Char>()
        var end = start
        for (i in start + 1 until minOf(text.length, start + 32)) {
            if (i - end > 5) break
            val c = text[i]
            if (c != text[i - 1] || !eligible(c) || deliberate(text, i - 1)) continue
            repeats.add(c)
            if (i >= start + 2 && text[i - 2] == c) triples.add(c)
            end = i + 1
        }
        return if (repeats.size >= 4 && triples.size >= 2 && end - start >= 14) end else start
    }
}
