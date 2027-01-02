// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Select complete source spans. Never splice a quantity onto another unit or move a negation. */
internal object DictationSpans {
    private const val number = "(?:[零〇一二三四五六七八九十百千万两]{1,9}|[0-9]{1,9}(?:[.][0-9]{1,4})?)"
    private const val day = "(?:大后天|今天|明天|后天|昨天|前天|(?:下个?|上个?|本)?(?:周|星期|礼拜)[一二三四五六日天]|(?:${number}月)?$number[日号])"
    private const val period = "(?:凌晨|早上|上午|中午|下午|晚上)"
    private const val hour = "(?:${number}点(?:半|钟|${number}分)?|[0-9]{1,2}[:：][0-9]{2})"
    private const val time = "(?:$period)?$hour"
    private const val units = "(?:万元|元钱|美元|块钱|元|块|个|辆|台|件|份|公里|张|天|小时|分钟|号楼|层|楼|人|次|千克|公斤|斤|箱|页|杯|瓶|米|厘米|毫升)"
    private const val marker = "[，,。 ]*(?:嗯|啊|哦)?[，, ]*(?:不对|我?说错了|口误)[，,。 ]*(?:改成|应该是|更正为|改为|是)?[，, ]*"
    private val pair = listOf("$day$time",day,time,"$number$units","[A-Za-z]{1,5}-?[0-9]{1,6}").map {
        Regex("($it)$marker($it)")
    }
    private val unit = Regex("^$number($units)$")
    private val date = Regex("(?:($number)月)?($number)[日号]")
    private val explicitYear = Regex("([0-9零〇一二三四五六七八九]{4})年\\s*$")
    private val clock = Regex("($number)(?:点(?:($number)分)?|[:：]([0-9]{2}))")
    private val signed = Regex("(?:负|[-−－+＋±])\\s*$")

    // Never discard a valid original just because a malformed correction was
    // recognized as a complete span. Without an explicit year February may have 29 days.
    fun validReplacement(text: String, preceding: String = ""): Boolean {
        for (m in date.findAll(text)) {
            val month = m.groups[1]?.let { VoiceNumberNormalizer.field(it.value) ?: return false }
            val day = VoiceNumberNormalizer.field(m.groupValues[2]) ?: return false
            val limit = when (month) {
                2 -> 29
                4, 6, 9, 11 -> 30
                null, in 1..12 -> 31
                else -> return false
            }
            if (day !in 1..limit) return false
            if (month == 2 && day == 29) {
                val year = explicitYear.find(preceding + text.take(m.range.first))?.groupValues?.get(1)
                if (year != null) {
                    val y = year.fold(0) { total, ch ->
                        total * 10 + (ch.digitToIntOrNull() ?: "零一二三四五六七八九".indexOf(ch).coerceAtLeast(0))
                    }
                    if (y == 0 || y % 4 != 0 || (y % 100 == 0 && y % 400 != 0)) return false
                }
            }
        }
        for (m in clock.findAll(text)) {
            val hour = VoiceNumberNormalizer.field(m.groupValues[1]) ?: return false
            val minute = (m.groups[2] ?: m.groups[3])?.let {
                VoiceNumberNormalizer.field(it.value) ?: return false
            } ?: 0
            if (hour !in 0..23 || minute !in 0..59) return false
        }
        return true
    }
    private val prefix = Regex(period)
    private val boundary = Regex("[零〇一二三四五六七八九十百千万两点.0-9A-Za-z]$")
    private val unsafe = Regex("[没勿别否禁止无未非]|不要|取消|或者|还是|如果|假如|是否|[?？]|不一定|不行|不发|不去")
    private val changes = Regex("不对|说错了|口误")
    // Only accept a complete rescheduling with the same activity stated twice.
    private val rescheduled = Regex(
        "^((?:我们|咱们|大家|我)?)($day)($period)?($hour)?(开会|见面|集合|出发|上课|培训|面试|报到|考试|复诊|聚餐|见客户)" +
            "$marker($day)($period)?($hour)?\\5([。！]?)$"
    )
    private val partialWeek = Regex("^(?:周|星期|礼拜)")
    // Require a repeated measure or a matching unit. Never invent a currency.
    private val price = Regex("^(($number)(?:份|箱|件|盒|本|张|瓶|个|台|套)[，, ]+)(每[份箱件盒本张瓶个台套])($number)(元|块钱|块|美元)?$marker\\3($number)(元|块钱|块|美元)?([，,。！].*|)$")
    private val correctedPayment = Regex("^((?:你|我|请你|麻烦你|请|请帮我)?(?:给他发|给她发|给我发|转给他|转给她|付给他|付给她|转账|付款|支付))($number)$marker($number)(元|块钱|块|美元)([。！]?)$")
    private val person = Regex("(发给|通知|联系|转给|安排给)([小老][\\u4e00-\\u9fff])$marker(?:\\1)?([小老][\\u4e00-\\u9fff])(?=[，。！, ]|$)")
    private const val roles = "(?:我|你|他|她)(?:妈妈?|爸爸?|哥哥?|姐姐?|弟弟?|妹妹?)"
    private val family = Regex("($roles)$marker($roles)")
    private const val numerals = "一二三四五六七八九十"
    private val item = Regex("第([$numerals])")
    private val header = Regex(
        "(?:([零〇两${numerals}百千万亿0-9０-９]+)个?(?:件事|点|要求|任务|步骤|建议|事项)(?:[，, ]*如下)?|清单|如下|待办|注意)[：:，,。 ]*$"
    )
    private val uncertainHeader = Regex("[不没勿]|并非|禁止|至少|至多|大约|可能|第$")
    private val ordinal = Regex("^(名|章|节|页|段|天|次|排|届|季|集|个|条|位|轮|组|课|期|部|批|本|站|种|步|人称|行|阶段|项|题|场|卷|版|层|号|类|单元)")

    fun correct(text: String): String {
        if (changes.findAll(text).take(2).count() != 1 || unsafe.containsMatchIn(text)) return text
        price.matchEntire(text)?.groupValues?.let { g ->
            if (g[1].trimEnd('，', ',', ' ').last() != g[3].last() ||
                g[5] != g[7] ||
                g[8].any { it in "不?" }) return text
            return g[1] + g[3] + g[6] + g[5] + g[8]
        }
        correctedPayment.matchEntire(text)?.groupValues?.let { g ->
            return g[1] + g[3] + g[4] + g[5]
        }
        rescheduled.matchEntire(text)?.groupValues?.let { g ->
            if ((g[3].isNotEmpty() && g[7].isEmpty()) || (g[4].isNotEmpty() && g[8].isEmpty()) ||
                ('月' in g[2] && '月' !in g[6]) ||
                (g[2].first() in "上下本" && partialWeek.containsMatchIn(g[6]))) return text
            val next = g[6] + g[7] + g[8]
            if (!validReplacement(next)) return text
            return g[1] + next + g[5] + g[9]
        }
        val hit = person.find(text) ?: family.find(text)
        if (hit != null) {
            val before = text.take(hit.range.first)
            val after = text.drop(hit.range.last + 1)
            if ("不" in before + after) return text
            val parts = hit.groupValues
            if (parts.size == 4) return before + parts[1] + parts[3] + after
            if (parts[1].first() == parts[2].first() && before.endsWith("是"))
                return before + parts[2] + after
        }
        for (pattern in pair) {
            val m = pattern.find(text) ?: continue
            val before = text.take(m.range.first)
            val after = text.drop(m.range.last + 1)
            if ("不" in before + after || boundary.containsMatchIn(before) ||
                before.endsWith("百分之") || signed.containsMatchIn(before) ||
                after.firstOrNull()?.let { it in "零一二三四五六七八九十百千万两0123456789" } == true) return text
            val (old, new) = m.destructured
            if (!validReplacement(new, before)) return text
            if (unit.matchEntire(old)?.groupValues?.last() != unit.matchEntire(new)?.groupValues?.last()) return text
            if (prefix.containsMatchIn(old) && !prefix.containsMatchIn(new)) return text
            if (old.endsWith("点") && after.startsWith("点")) return text
            if (old.any { it in "点:" } && !new.any { it in "点:：" }) return text
            if (old.startsWith("下") && !new.startsWith("下") && new.startsWith("周")) return text
            if (old.contains('月') && !new.contains('月')) return text
            if (old.endsWith("号") && after.startsWith("楼") && !before.endsWith("在")) return text
            return before + new + after
        }
        return text
    }

    fun hasListHeader(text: String): Boolean {
        val first = text.indexOf("第一")
        return first > 0 && header.containsMatchIn(text.take(first))
    }

    fun layout(text: String): String = list(text, numbered = true)

    // The original column must keep the speaker's words, even when a numbered rewrite is offered.
    fun punctuateList(text: String): String {
        if (text.length !in 8..512 || "第一" !in text || "第二" !in text ||
            "原话" in text || DictationRepair.disallow(text) ||
            text.any { it.isWhitespace() || it in "，。：；、,!?！？;:" }) return text
        return list(text, numbered = false)
    }

    private fun list(text: String, numbered: Boolean): String {
        val marks = item.findAll(text).take(11).toList()
        if (marks.size !in 2..10) return text
        val head = text.take(marks.first().range.first)
        if (head.isEmpty()) {
            if (marks.size < 3) return text
        } else {
            val match = header.find(head) ?: return text
            if (uncertainHeader.containsMatchIn(head.take(match.range.first))) return text
            // Compare the entire numeral. A suffix of 十二 must never validate a two-item list.
            val count = match.groups[1]?.value
            if (count != null) {
                val digits = count.map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
                if (digits != marks.size.toString() && count != numerals[marks.size - 1].toString() &&
                    !(count == "两" && marks.size == 2)) return text
            }
        }
        val rows = marks.mapIndexed { i, m ->
            if (m.groupValues[1][0] != numerals[i]) return text
            // 第一百页 is a page reference, not a first item whose text starts with 百页.
            val first = text.getOrNull(m.range.last + 1) ?: return text
            if (first in "十百千万亿" || (i == 9 && first in numerals)) return text
            val value = text.substring(m.range.last + 1, marks.getOrNull(i+1)?.range?.first ?: text.length)
                .trim('，', '、', ' ', ',', '。', '；', ';')
            if (value.length !in 2..80 || ordinal.containsMatchIn(value)) return text
            if (numbered) "${i + 1}. $value" else "${m.value}，$value"
        }
        if (!numbered) return (if (head.isEmpty()) "" else "$head，") + rows.joinToString("；")
        return (if (head.isEmpty()) "" else head.trimEnd('，',',','。',' ',':','：') + "：\n") + rows.joinToString("\n")
    }
}

