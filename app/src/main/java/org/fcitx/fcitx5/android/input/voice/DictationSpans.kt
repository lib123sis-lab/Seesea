// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Select complete source spans. Never splice a quantity onto another unit or move a negation. */
internal object DictationSpans {
    private const val number = "(?:[零〇一二三四五六七八九十百千万两]{1,9}|[0-9]{1,9}(?:[.][0-9]{1,4})?)"
    private const val day = "(?:大后天|今天|明天|后天|昨天|前天|(?:下个?|上个?|本)?(?:周|星期|礼拜)[一二三四五六日天]|(?:${number}月)?$number[日号])"
    private const val period = "(?:凌晨|早上|上午|中午|下午|晚上)"
    private const val time = "(?:$period)?(?:${number}点(?:半|钟|${number}分)?|[0-9]{1,2}[:：][0-9]{2})"
    private const val units = "(?:万元|元钱|美元|块钱|元|块|个|辆|台|件|份|公里|张|天|小时|分钟|号楼|层|楼|人|次|千克|公斤|斤|箱|页|杯|瓶|米|厘米|毫升)"
    private const val marker = "[，,。 ]*(?:嗯|啊|哦)?[，, ]*(?:不对|我?说错了|口误)[，,。 ]*(?:改成|应该是|更正为|改为|是)?[，, ]*"
    private val pair = listOf("$day$time",day,time,"$number$units","[A-Za-z]{1,5}-?[0-9]{1,6}").map {
        Regex("($it)$marker($it)")
    }
    private val unit = Regex("^$number($units)$")
    private val prefix = Regex(period)
    private val boundary = Regex("[零〇一二三四五六七八九十百千万两点.0-9A-Za-z]$")
    private val unsafe = Regex("[没勿别否禁止无未非]|不要|取消|或者|还是|如果|假如|是否|[?？]|不一定|不行|不发|不去")
    private val changes = Regex("不对|说错了|口误")
    private val person = Regex("(发给|通知|联系|转给|安排给)([小老][\\u4e00-\\u9fff])$marker(?:\\1)?([小老][\\u4e00-\\u9fff])(?=[，。！, ]|$)")
    private const val roles = "(?:我|你|他|她)(?:妈妈?|爸爸?|哥哥?|姐姐?|弟弟?|妹妹?)"
    private val family = Regex("($roles)$marker($roles)")
    private val item = Regex("第([一二三四五六七八九十])")
    private val header = Regex("(?:[两二三四五六七八九十]个?(?:件事|点|要求|任务|步骤|建议|事项)|清单|如下|待办|注意)[：:，,。 ]*$")
    private val ordinal = Regex("^(名|章|节|页|段|天|次|排|届|季|集|个|条街|位|轮|组|课|期|部|批|本|站|种|步)")

    fun correct(text: String): String {
        if (changes.findAll(text).take(2).count() != 1 || unsafe.containsMatchIn(text)) return text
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
                before.endsWith("百分之") || before.endsWith("负") ||
                after.firstOrNull()?.let { it in "零一二三四五六七八九十百千万两0123456789" } == true) return text
            val (old, new) = m.destructured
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

    fun layout(text: String): String {
        val marks = item.findAll(text).take(11).toList()
        if (marks.size !in 2..10) return text
        val head = text.take(marks.first().range.first)
        if (head.isNotEmpty() && !header.containsMatchIn(head)) return text
        if (head.isEmpty() && marks.size < 3) return text
        val rows = marks.mapIndexed { i, m ->
            if (m.groupValues[1][0] != "一二三四五六七八九十"[i]) return text
            val value = text.substring(m.range.last + 1, marks.getOrNull(i+1)?.range?.first ?: text.length)
                .trim('，', '、', ' ', ',', '。', '；', ';')
            if (value.length !in 2..80 || ordinal.containsMatchIn(value)) return text
            (i+1).toString() + ". " + value
        }
        return (if (head.isEmpty()) "" else head.trimEnd('，',',','。',' ',':','：') + "：\n") + rows.joinToString("\n")
    }
}

