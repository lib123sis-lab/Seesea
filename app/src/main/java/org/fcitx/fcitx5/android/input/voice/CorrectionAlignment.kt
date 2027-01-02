// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Align a series of spoken fragments to one source span. A prefix or a tail
 * may be repeated or omitted. Neither may be replaced by an unrelated clause. */
internal object CorrectionAlignment {
    private const val gap = "[，, ]{0,4}"
    private const val mistake = "(?:刚才)?(?:(?<![等接给叫让找送])我)?(?:刚刚?|又)?(?:说|讲|读|念|记|看|听|写|报|算|数)(?:错|岔|反|混|倒)了"
    private const val confirmed = "(?:刚刚?|最后|最终)(?:确认|核实|查过|问过|确定|定下|定)了?(?:在|为|是)?"
    private const val revise = "(?:(?:还是|最后|最终)再?)?(?:改|换|调整)(?:为|成|到)"
    private const val cue = "(?:$mistake|$confirmed|$revise|不对|口误|哦不|纠正一下|更正一下|改一下|我说的是|应该是|不是[，,])"
    private val separator = Regex(
        "$gap(?:(?:啊|哎|诶|呃|哦|噢|抱歉|不好意思|等等|等一下|算了|不[，,])$gap){0,2}" +
            "(?:$cue$gap){1,3}(?:是|就定在)?$gap"
    )
    private val explicit = Regex("$mistake|$confirmed|不对|口误|哦不|纠正一下|更正一下|不是|反了|换个顺序|(?:最后|最终)再?改[到成为]|不[，,]$gap(?:$revise|应该是)|哦[，,]${gap}应该是")
    private val unsafe = Regex("签名为|不能改|先别|不要|不必|千万别|可能|也许|大约|好像|似乎|说不定|未必|不一定|不确定|大概|假如|如果|若是|要是|或者|要么|还是说|例如|据说|之前说|听说|谁说|你说|他说|她说|问过我|假设|[?？!！；;：:\\n]|[吗呢]。?$")
    private val conflict = Regex("不|没|别|勿|禁|未|或者|还是|再加|另外|还有|然后|同时|取消|和|以及|[，,。 ]")
    private val completed = Regex("$mistake|改|更正|纠正|确认|最后|最终|记岔|记混|核实|我说的是")
    private val weekdayEnd = Regex("$weekday$")
    private val continuation = Regex("(?:到|去|再|然后|就|后|开始|之前|以后)[一-鿿]{1,12}")
    private val originalCue = Regex("(?:在|到|从|去|坐|第|为|是|选|定|填|写|由|给|让|叫|找|联系|通知|安排|每人|每位|每份|每天|每件|每箱|印|订|带|要|备|买|寄|留|送|等)$")
    private const val n = "(?:[0-9]{1,5}|[零〇一二三四五六七八九十两百]{1,5})"
    private const val title = "(?:先生|女士|老师|同学|主任|主管|经理|工程师|师傅|教授|医生|律师|董事|队长|工|总)"
    private const val who = "(?:[小老阿][一-鿿]|(?!给|请|让|找|由|是|叫|填|写|知|系)[一-鿿]{1,2}$title)"
    private const val weekday = "(?:下下|下|本|这|上)?(?:周|星期|礼拜)[一二三四五六日天]"
    private const val month = "(?:${n}月|下个?月|本月|这个?月)"
    private const val date = "(?:$weekday|大后天|后天|今天|明天|(?:$month)?$n[号日](?!楼|门|厅|线|口|车|桌|室|机))"
    private const val period = "(?:凌晨|早上|上午|中午|下午|晚上)"
    private const val minute = "(?:一刻|三刻|半|${n}分?)"
    private const val clock = "(?:$period)?${n}点(?:$minute)?"
    private const val position = "(?:号楼|号门|号口|号厅|号线|号车厢|号窗口|号桌|号室|号机|层|楼|排|座|桌|页|章|卷|册|节|班|组|室|站|区|场|行|列|项|栋|单元|箱|盒|份|袋|本|张|杯|台|件|个|人|辆|条|小时|分钟|秒钟|秒|公斤|克|米|厘米|毫米|元|万元|美元)"
    private const val index = "第?$n$position"
    private val spans = Regex("(?:$index){1,3}|$clock|$date|$who")
    private val indexParts = Regex("(第?)$n($position)")
    private val time = Regex("($period)?($n)点(?:($n)分?|半|一刻|三刻)?")
    private val calendar = Regex(date)
    private val person = Regex(who)
    private val typed = setOf("clock", "date", "day", "person")
    private val bareNumber = Regex("[0-9零〇一二三四五六七八九十两百千万.负+\\-]$")
    private val restricted = Regex("数量|是否|估计|左右|大约|大概|多于|少于|最多|至少|仅限")
    private val hourOnly = Regex("^(?:早上|上午|中午|下午|晚上|凌晨)")
    private val personRole = Regex("(?:给|让|找|联系|通知|由|请|叫|派|安排|收件人[是填写]|联系人[是填写])$")
    private val adjunct = Regex("[，, ]+[^，,。]{2,32}$")

    private fun shape(value: String): String? {
        if (person.matches(value)) return "person"
        time.matchEntire(value)?.let {
            val (zone,h,m) = it.destructured
            val hour = VoiceNumberNormalizer.field(h) ?: return null
            if (hour !in 0..23 || (zone.isNotEmpty() && hour !in 1..12) || (zone == "下午" && hour >= 9)) return null
            if (m.isNotEmpty() && (VoiceNumberNormalizer.field(m) ?: return null) !in 0..59) return null
            return "clock"
        }
        if (calendar.matches(value)) {
            if (!DictationSpans.validReplacement(value)) return null
            return if (value.last() in "号日") "date" else "day"
        }
        val parts = indexParts.findAll(value).toList()
        if (parts.isEmpty() || parts.joinToString("") { it.value } != value) return null
        return parts.joinToString("/") { it.groupValues[1] + it.groupValues[2] }
    }

    // Reordering requires literal confirmation in reverse order. Never
    // calculate an implied amount or guess which digits a speaker meant.
    private val inverted = Regex("([0-9零〇一二三四五六七八九]{2,12})$gap(?:我)?(?:念|说|读|写|报)(?:反|倒|颠倒)了${gap}是?([0-9零〇一二三四五六七八九]{2,12})$")
    private val reverse = Regex("先(去|到|看|查|送|接|取|发|联系|通知)([一-鿿]{2,9})$gap(然后|再|之后)\\1([一-鿿]{2,9})$gap(?:换个顺序|顺序反了|顺序说反了)${gap}先\\1?\\4$gap(?:后|再|然后)\\1?\\2$")
    private val contrast = Regex("${gap}不是($who)${gap}是($who)$")

    // A second confirmation may include its own reason. Preserve the
    // reason, and only collapse values with the same explicit counter.
    private val finalCount = Regex("^(.{1,28}?)($index)$gap(?:不对|哦不|口误|说错了)${gap}是?($index)[，, ]+((?:算上|加上|包括|扣除|除去)[一-鿿]{1,8}?)[，, ]*(?:最后|最终|总共|一共)([一-鿿]{1,5}?)($index)$")
    private val finalOrdinal = Regex("^(.{1,26}?)(第$n[页章节卷册])[，, ]+(?:$cue)${gap}是?(第$n[页章节卷册])[，, ]+(?:$cue)${gap}(?:我)?(?:手上|手头|手里|眼前|正在看)(?:的|这[份本篇册])(?:其实|实际)?是(第$n[页章节卷册])$")
    private val action = Regex("(?:印|订|买|寄|发|带|送|留|备|准备|预订|购买|需要|打印|复印|寄出)")
    private val laterCount = Regex("[，, ]+[^，,。]{0,16}(?:最终|最后|总共|一共|合计)[^，,。]{0,6}$index")
    fun unresolvedCount(s: String) = laterCount.containsMatchIn(s) && spans.findAll(s).take(2).count() >= 2

    fun resolve(raw: String): String? {
        if (raw.length !in 7..168 || !explicit.containsMatchIn(raw) || unsafe.containsMatchIn(raw)) return null
        val stop = if (raw.endsWith('。')) "。" else ""
        val s = raw.removeSuffix(stop)
        finalCount.matchEntire(s)?.let {
            val (prefix, a, b, reason, verb, c) = it.destructured
            if (!conflict.containsMatchIn(reason) && action.matches(verb) && prefix.endsWith(verb) && !conflict.containsMatchIn(prefix) &&
                !spans.containsMatchIn(prefix) && !spans.containsMatchIn(reason) &&
                shape(a) != null && shape(a) == shape(b) && shape(a) == shape(c))
                return reason + "，" + prefix + c + stop
        }
        finalOrdinal.matchEntire(s)?.let {
            val (prefix, a, b, c) = it.destructured
            if (prefix.endsWith("是") && !conflict.containsMatchIn(prefix) && !spans.containsMatchIn(prefix) &&
                a.last() == b.last() && b.last() == c.last()) return prefix + c + stop
        }
        inverted.find(s)?.let {
            val (a,b) = it.destructured
            val before = s.take(it.range.first)
            if (a.reversed() == b && !bareNumber.containsMatchIn(before) && !conflict.containsMatchIn(before))
                return before + b + stop
        }
        reverse.find(s)?.let {
            val (action,a,link,b) = it.destructured
            val before = s.take(it.range.first)
            if (!conflict.containsMatchIn(before + a + b)) return before+"先"+action+b+link+action+a+stop
        }
        contrast.find(s)?.let {
            val (old,new) = it.destructured
            val before = s.take(it.range.first)
            val at = before.indexOf(old)
            if (at >= 0 && at == before.lastIndexOf(old) && !conflict.containsMatchIn(before + new) &&
                personRole.containsMatchIn(before.take(at))) return before.replaceRange(at, at + old.length, new) + stop
        }
        val firstMarker = explicit.find(s) ?: return null
        val start = separator.findAll(s).firstOrNull { it.range.last >= firstMarker.range.first } ?: return null
        if (start.range.first == 0) return null
        val pieces = listOf(s.take(start.range.first)) + separator.split(s.drop(start.range.last + 1), 6)
        if (pieces.size !in 2..6 || pieces.any(String::isEmpty)) return null
        val tail = adjunct.find(pieces.last())?.value.orEmpty()
        if ("还是" in tail || "要不" in tail || explicit.containsMatchIn(tail) || separator.containsMatchIn(tail)) return null
        val final = pieces.last().removeSuffix(tail)
        val ending = if (final.endsWith('吧')) "吧" else ""
        val parts = pieces.dropLast(1) + final.removeSuffix(ending)
        if (parts.any { conflict.containsMatchIn(it) || restricted.containsMatchIn(it) }) return null
        val first = parts.first()
        if (pieces.size > 2 && !completed.containsMatchIn(s)) return null
        if (separator.find(first)?.let { spans.containsMatchIn(first.take(it.range.first)) } == true) return null
        val candidates = spans.findAll(first).mapNotNull { old ->
            align(first, old, parts.drop(1))
        }.take(2).toList()
        return candidates.singleOrNull()?.plus(ending + tail + stop)
    }

    private fun align(first: String, original: MatchResult, rest: List<String>): String? {
        val before = first.take(original.range.first)
        var after = first.drop(original.range.last + 1)
        val kind = shape(original.value) ?: return null
        if (after.length > 12 || (bareNumber.containsMatchIn(before) && !weekdayEnd.containsMatchIn(before)) || spans.containsMatchIn(after)) return null
        if (kind == "person" && !personRole.containsMatchIn(before)) return null
        if (kind !in typed && !originalCue.containsMatchIn(before) &&
            !original.value.startsWith("第")) return null
        var value = original.value
        for ((i, fragment) in rest.withIndex()) {
            val next = spans.find(fragment) ?: return null
            val lead = fragment.take(next.range.first)
            val suffix = fragment.drop(next.range.last + 1)
            if (lead.isNotEmpty() && (!before.endsWith(lead) || lead.length > 8)) return null
            if (suffix.isNotEmpty() && !after.startsWith(suffix)) {
                if (i != rest.lastIndex || after.isNotEmpty() || !continuation.matches(suffix)) return null
                after = suffix
            }
            if (shape(next.value) != kind) return null
            if (kind == "date" && (('月' in value && '月' !in next.value) ||
                    !DictationSpans.validReplacement(next.value, before))) return null
            if (kind == "day" && value.startsWith("下") && !next.value.startsWith("下")) return null
            val zone = if (kind == "clock" && !hourOnly.containsMatchIn(next.value))
                hourOnly.find(value)?.value.orEmpty() else ""
            value = zone + next.value
            if (shape(value) != kind) return null
        }
        return before + value + after
    }
}
