// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Resolve an explicit sequence only if every replacement refers to the same slot.
 * Preserve spelling and units exactly as spoken. Never combine unrelated updates. */
internal object SpokenRepairs {
    private const val sep = "[，,。 ]*"
    private const val day = "(?:(?:下下|下|这|本|上)?(?:周|星期|礼拜)[一二三四五六日天]|大后天|后天|明天|今天)"
    private const val clock = "(?:凌晨|早上|上午|中午|下午|晚上)?(?:[01]?[0-9]|2[0-3]|[一二两三四五六七八九十]|十[一二三四五六七八九]|二十[一二三]?|零)点(?:半|[一二三四五六七八九十]{1,3}分)?"
    private const val num = "(?:[零一二三四五六七八九十百千万两]{1,8}|[0-9]{1,7}(?:[.][0-9]{1,3})?)"
    private const val measure = "公斤|千克|公里|厘米|毫升|小时|分钟|秒钟|秒|层|箱|盒|个|份|张|本|台|米|套|人|件|杯|袋|桶|元|块钱|万元|美元|根|包|批|辆|瓶|页|支|封|块|斤|罐|捆|卷|双|把|条"
    private val marker = Regex("$sep(?:哦|啊|嗯|呃)?(?:还是不对|又说错了|说错了|口误|不对|哦不|我重说|重说一下|更正一下|改一下|改成|算了还是|等等改成|最后定在|最终定在|最后定|最终定)$sep(?:应该是|改为|改成|改到|换成|是|就定在|最后定在|最后定)?$sep")
    private val risky = Regex("还是算了|或者|要不|可能|未必|大概|说不定|不一定|好像|好不好|据说|听说|原来是|举例|怎么|也许|是否|似乎|除非|如果|犹豫|没决定|考虑|再说|不确定|不对[劲称等付吧吗啊呀]|零下|[？?！!；;：:负]|(?:他说|她说|说过|问我|我说过|别人说|刚才说)|[吗呢吧]。?$")
    private val unsafePart = Regex("不是|别|没|禁止|否|不|还有|另外|同时|再给|然后|取消|并且|以及|也要|还要|千万|之前|之后|改成|(?<!地点|地址)改到|还得|还是|等一下|再加|另加|再来|[。？！,，]")
    private val qty = Regex("($num)($measure)([一-鿿]{0,8})$")
    private val numberBefore = Regex("[-+负点.0-9零〇一二三四五六七八九十百千万两]$")
    private val amountVerb = Regex("(?:铺|放|保留|静置|印|留|寄|发|买|带|拿|准备|采购|要|订|定|预留|打印|预订|送|订购|改为|按|换成|需要|下单|合计|数量是|共)$")
    private val role = Regex("(交给|转给|发给|寄给|送到|送去|寄到|发到|联系|通知|给|抄送给|请|让|安排|订的是|要的是|选的是|颜色是|定的是)([一-鿿]{2,13})$")
    private val whenSlot = Regex("((?:$day)?$clock|$day)(开会|见面|讨论|集合|出发|吃饭|提交|上课|出差|交稿|见|走)?$")
    private val previousWeek = Regex("^(?:下下|下|本|上|这)(?:周|星期|礼拜)")
    private val bareWeek = Regex("^(?:周|星期|礼拜)")
    private val period = Regex("凌晨|早上|上午|中午|下午|晚上")
    private val date = Regex(day)
    private val task = Regex("(接车|接站|负责|主持|发言|取件|送货|讲课|参加|来|去)$")
    private val splitAssignment = Regex("^([^，,。]{2,12})和([^，,。]{2,12})都(发给|交给|转给|寄给)([一-鿿]{2,5})$")
    private val updatedMeeting = Regex("^(?:原来)?(约了[一-鿿]{2,6})($day)在([一-鿿]{2,12})(见面|集合|见|开会)$")
    private val meetingEnd = Regex("^($day)[，, ]*(?:地点|地址)(?:改到|改为|换到)([一-鿿]{2,12})$")

    // A chain may end with a separate, unrelated instruction after a comma.
    // Preserve that clause verbatim. Every proposed value must fit one typed slot.
    private val correction = Regex("[，, ]*(?:哎|啊|哦|呃|嗯|等等[，, ]*|等一下[，, ]*)?(?:(?:(?<![等给让找叫送接])我)?又?说错了|还是不对|(?:还是|最后|最终)?再?改[到成为]|我?记错了|口误|改一下|不对|哦不|更正一下|最终(?:确认|确定|定)(?:在|为)?|最后(?:确认|确定|定)(?:在|为)?|纠正一下|刚确认了|刚确定了|刚问过了|刚刚确认了|刚确定下来|不[，, ]+改到)[，, ]*(?:改成|改为|改到|应该是|就定在|是)?[，, ]*")
    private val suffix = Regex("[，, ]+(?:另外|另加|其余|其他|时间|地点|地址|只[需用]|[一-鿿]{1,5}(?:不变|照旧|照常|别动|朝上|朝下|不改))[^，,。！？]{0,28}$")
    private val chainHeads = listOf(
        Regex("(?:订在|安排在|预约|约在|开会时间是|时间改为|出发时间是|改到|挪到)$") to
            Regex("$day(?:凌晨|早上|上午|中午|下午|晚上)(?:$clock)?"),
        Regex("(?:是|在|到|去|订|选|换到|定在|安排在)$") to Regex("(?:第)?$num(?:号楼|号厅|号门|号线|号车厢|号会议室|室|层|楼|排|座|号窗口)"),
        Regex("(?:是|在|调整为|换到|换成|定在|改为)$") to Regex("第${num}排第${num}(?:座|号)"),
        Regex("(?:设成|设为|定为|定在|出价|预算为|报价为|改为|价格是)$") to Regex("$num(?:元|万元|块钱|美元)"),
        Regex("(?:印成|改成|印|选|换成|选用)$") to Regex("[一-鿿]{1,2}底[一-鿿]{1,2}字"),
        Regex("(?:到|去|在|从)$") to Regex("(?:[东西南北正后前]{1,2}(?:站|门)|[一-鿿]{2,6}(?:机场|码头|路口|出口))"),
        Regex("(?:由|让|安排)$") to Regex("[一-鿿]{2,4}(?:顶班|顶|负责|值班|接手|主持|出席)")
    )
    private val movement = setOf("到", "去", "在", "从")
    private val tailTask = Regex("接我|接你|接人|集合|见面|会合|等我|等你|下车|上车")
    private val fixedEnding = Regex("(?:顶班|顶|负责|值班|接手|主持|出席|站|号楼|号厅|号门|号线|号车厢|号会议室|号窗口|室|层|楼|排|门|机场|码头|路口|出口|万元|美元|元|块钱|座|号)$")
    private val rejected = Regex("不|别|没|未|无|禁|又|另外|取消|还是|换个|也|或者|可能|但是|同时|再|已经|应该|还有|先后|一起|然后|增加|改成|改到|改为|[。；，, ]")
    private val decisive = Regex("改[成为到]|更正|说错|口误|记错|确认了|确定|最后定|最终定|最后确认|最终确认|纠正")
    private const val namedPerson = "(?:[小老][一-鿿]|[一-鿿]{1,3}(?:老师|经理|主管|师傅|先生|女士|主任|医生|教授|同学))"
    private val recipient = Regex("(寄给|发给|送给|交给|转给|通知|联系|抄送给|收件人是|收件人写|收件人填)($namedPerson)$")
    private val person = Regex(namedPerson)
    private val wrongRole = Regex("给|要|和|或|到|去|让|转|寄|交|请|发|帮|先|后|找|带|来|通知|联系|负责|主持|再|收件人")
    private fun correctedRecipient(parts: List<String>): String? {
        val head = recipient.find(parts.first()) ?: return null
        val (verb, original) = head.destructured
        val names = listOf(original) + parts.drop(1).map { it.removePrefix(verb) }
        if (names.any { wrongRole.containsMatchIn(it) || !person.matches(it) }) return null
        return parts.first().take(head.range.first) + verb + names.last()
    }

    private fun chain(text: String): String? {
        val pieces = correction.split(text,6)
        if (pieces.size !in 3..5 || pieces.any { it.length < 2 }) return null
        val end=suffix.find(pieces.last())?.value.orEmpty()
        if (correction.containsMatchIn(end)) return null
        val clean=pieces.last().removeSuffix(end)
        val ending=if (clean.endsWith("吧")) "吧" else ""
        val values=pieces.dropLast(1)+clean.removeSuffix(ending)
        if (values.any { rejected.containsMatchIn(it) || it.contains("说") || it.contains("问") }) return null
        val first=values.first()
        if (!decisive.containsMatchIn(text) && '，' !in text && ',' !in text) return null
        quantity(values)?.let { return it+ending+end }
        if (decisive.containsMatchIn(text)) {
            correctedRecipient(values)?.let { return it+ending+end }
            time(values)?.let { return it+ending+end }
        }
        for ((head,slot) in chainHeads) {
            for (i in maxOf(1,first.length-20) until first.length) {
                val prefix=first.take(i)
                val verb=head.find(prefix)?.value ?: continue
                val original=first.drop(i)
                val task=if (verb in movement) tailTask.matchAtEnd(original) else ""
                val value=original.removeSuffix(task)
                if (!slot.matches(value)) continue
                val fixed=fixedEnding.matchAtEnd(value)
                var last=value
                for (segment in values.drop(1)) {
                    val next = segment.removePrefix(verb).removeSuffix(task)
                    if (!slot.matches(next) || fixedEnding.matchAtEnd(next)!=fixed) return null
                    last=next
                }
                return prefix+last+task+ending+end
            }
        }
        return null
    }
    private fun Regex.matchAtEnd(s: String) = find(s)?.takeIf { it.range.last==s.lastIndex }?.value.orEmpty()

    private fun quantity(parts: List<String>): String? {
        val original = qty.find(parts.first()) ?: return null
        val prefix = parts.first().take(original.range.first)
        if (prefix.isEmpty() || numberBefore.containsMatchIn(prefix) || !amountVerb.containsMatchIn(prefix)) return null
        val (_,unit,item) = original.destructured
        var value = ""
        for (part in parts.drop(1)) {
            val next = qty.find(part) ?: return null
            val verb = part.take(next.range.first)
            val (n,u,label) = next.destructured
            if (verb.isNotEmpty() && (!prefix.endsWith(verb) || !amountVerb.matches(verb))) return null
            if (u!=unit || label.isNotEmpty() && label!=item || item.startsWith("钱") && label!=item) return null
            value=n
        }
        return prefix+value+unit+item
    }

    private fun time(parts: List<String>): String? {
        val original = whenSlot.find(parts.first()) ?: return null
        val prefix = parts.first().take(original.range.first)
        if (numberBefore.containsMatchIn(prefix) || !DictationSpans.validReplacement(original.value)) return null
        var (value,action) = original.destructured
        for (part in parts.drop(1)) {
            val m = whenSlot.matchEntire(part) ?: return null
            val (next,what) = m.destructured
            if (previousWeek.containsMatchIn(value) && bareWeek.containsMatchIn(next)) return null
            if (what.isNotEmpty() && action.isNotEmpty() && action!=what) return null
            if (what.isNotEmpty()) action=what
            val previousDay = date.find(value)?.value.orEmpty()
            val nextDay = date.find(next)?.value.orEmpty()
            val previousClock = value.removePrefix(previousDay)
            val nextClock = next.removePrefix(nextDay)
            if (previousDay.isEmpty() && nextClock.isEmpty()) return null
            if (previousClock.isEmpty() && nextDay.isEmpty()) return null
            if (nextDay.isNotEmpty() && nextDay != previousDay && nextClock.isNotEmpty() &&
                period.containsMatchIn(previousClock) && !period.containsMatchIn(nextClock)) return null
            val time = if (nextClock.isEmpty()) previousClock else
                (if (period.containsMatchIn(nextClock)) "" else period.find(previousClock)?.value.orEmpty()) + nextClock
            value = nextDay.ifEmpty { previousDay } + time
            if (!DictationSpans.validReplacement(value)) return null
            val zone = period.find(time)?.value
            if (zone != null) {
                val h = VoiceNumberNormalizer.field(time.removePrefix(zone).substringBefore("点")) ?: return null
                if (h !in 1..12 || (zone == "下午" && h >= 9)) return null
            }
        }
        return prefix+value+action
    }

    // Only a final instruction closes a choice between times. An open question
    // must not be shortened to the first of the two alternatives.
    private val finalClock = Regex("[，, ]+还是($clock)((?:来|去)?(?:接[我你他她]|接人|见面|会合|集合|出发|开会|上课|吃饭|等[我你])吧[。]?)$")
    private val appointment = Regex("(?:我们|咱们|请|麻烦你)?(?:$day)?$clock")
    private val laterClock = Regex(clock)
    private val choice = Regex("点(?:半|[一二三四五六七八九十]{1,3}分)?[，, ]*还是$clock")

    private fun settleClock(text: String): String? {
        val last = finalClock.find(text) ?: return null
        val earlier = correction.split(text.take(last.range.first), 5)
        if (earlier.size !in 2..4 || !appointment.matches(earlier.first())) return null
        if (earlier.drop(1).any { !laterClock.matches(it) }) return null
        return time(earlier + last.groupValues[1])?.plus(last.groupValues[2])
    }

    fun resolve(text: String): String? {
        if (text.length !in 7..168) return null
        if ("还是" in text && choice.containsMatchIn(text) && correction.containsMatchIn(text)) {
            return settleClock(text) ?: text
        }
        val finalDecision = "最后确认" in text || "最终确认" in text || "最后定" in text || "最终定" in text || "最后确定" in text || "最终确定" in text
        if (risky.containsMatchIn(if (finalDecision) text.removeSuffix("。").removeSuffix("吧") else text)) return null
        val stop = if (text.endsWith("。")) "。" else ""
        val body = text.removeSuffix(stop)
        chain(body)?.let { return it+stop }
        val parts = marker.split(body,6)
        if (parts.size !in 2..5 || parts.any { it.isBlank() || unsafePart.containsMatchIn(it) }) return null
        if (parts.size==2 && "不对" !in text && "说错" !in text && "更正" !in text && "口误" !in text) return null
        val first=parts.first()
        val last=parts.last()
        if (parts.size==2) splitAssignment.matchEntire(first)?.let {
            val (a,b,verb,person)=it.destructured
            if (last.startsWith(b+"只"+verb) && last.removePrefix(b+"只"+verb).length in 2..5)
                return a+verb+person+"，"+last+stop
        }
        if (parts.size==3 && date.matches(parts[1])) updatedMeeting.matchEntire(first)?.let {
            val (prefix,_,_,action)=it.destructured
            val (newDay,newPlace)=meetingEnd.matchEntire(last)?.destructured ?: return null
            return prefix+newDay+"在"+newPlace+action+stop
        }
        quantity(parts)?.let { return it+stop }
        if (parts.size==2 && "改" !in text && "最后" !in text) return null
        // Repeating two bare "不对" schedule fragments can also be a question
        // or a comparison. Require a final decision or a change verb for dates.
        if ("最后" in text || "最终" in text || "改成" in text || "改到" in text || "就定" in text)
            time(parts)?.let { return it+stop }
        val head = role.find(first) ?: return null
        val (verb,objectText)=head.destructured
        if (verb=="给" || objectText.contains(verb)) return null
        val replacements=parts.drop(1).map { it.removePrefix(verb) }
        if (listOf(objectText).plus(replacements).any { it.length !in 2..13 || it.any { c -> c !in '一'..'鿿' } ||
                '和' in it || '或' in it || '又' in it || '并' in it || '再' in it || '也' in it }) return null
        if (!verb.endsWith("是") && parts.drop(1).any { !it.startsWith(verb) }) return null
        if (verb=="请" || verb=="让" || verb=="安排") {
            val action=task.find(objectText)?.value ?: return null
            if (!replacements.last().endsWith(action)) return null
        } else if (!verb.endsWith("是") && replacements.any { task.containsMatchIn(it) }) return null
        return first.take(head.range.first)+verb+replacements.last()+stop
    }
}
