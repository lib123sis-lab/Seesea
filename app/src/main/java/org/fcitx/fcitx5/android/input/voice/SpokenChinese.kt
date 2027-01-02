// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.translation.HyRewrite
import org.fcitx.fcitx5.android.input.translation.DictationContext

/** Edit a dictation, never the surrounding editor. Keep uncertainties and requests as such. */
internal object SpokenChinese {
    private val verbatim = Regex("照着念|原话|原文|原样|照抄|逐字|照读|不要改|别改|不要整理|保留原(?!始(?:数据|材料|文件|记录|凭证|照片|版本))|读作|念作|怎么写|这句话|这几个字|这段话|口头禅|[“”‘’「」『』\"<>]|https?://|www\\.|[\\u0060@]|(?:他|她|老师|同事|朋友|客户)(?:说|问)|我说过")
    private const val sep = "[，,。；、\\s]*"
    // 看 belongs to 问问 only at a pause. In 看病 or 看展 it begins the question.
    private const val ask = "问问(?:看(?=[，,、 ]))?"
    private const val lead = "(?:^|(?<=[。？！；\\n]))"
    private val marker = Regex("不对|口误|说错了|哦不|更正一下|重新说一下|应该改成|我刚才讲错了")
    private val repair = Regex("(?:(?:哎|啊|哦|诶|嗯|呃)$sep)?(?:不对(?:$sep(?:是我)?(?:刚才)?说错了)?|(?:我(?:刚才)?)?(?:说错了|讲错了)|口误|哦不|更正一下|重新说一下|应该改成)$sep(?:应该是|改成|改到|改为|换成|换到|是指|是)?$sep")
    private val repeatedClause = Regex("^(我(?:们)?(?:打算|准备|计划|想要|想|要|会|明天|今天|下周)|请(?:你|您)?(?:帮我|把)|麻烦(?:你|您)|会议定在|时间定在|地址是|地点是|收件人是|我去|我们去|我要去|我要买|我要发给)(.{1,32})$")
    private val disputed = Regex("[别没勿否禁无未非不?？]|如果|假设|是不是|还是|或者|原来|可能|他问|你说|听说|请问|只是|也许|为例")
    private val protectedFacts = Regex("[0-9０-９]+(?:[.:：][0-9０-９]+)*|[A-Za-z]+|[零〇一二三四五六七八九十百千万亿两]+(?:点|月|日|号|天|元|次|份|时|分|年)|不得|不能|不要|不必|不会|不用|尚未|没有|否认|[不没勿禁止无别未非]|可能|大概|也许|应该|估计|预计|大约")
    private val address = Regex("^((?:我(?:想|要|准备|打算)?|麻烦你|请你|请|请帮我|帮我)?(?:发给|联系|通知|转给|交给|去|买|订|改成|约在|改到|定在|安排在))([一-鿿]{2,8})$")
    private val replacement = Regex("^([一-鿿]{2,8})([。！]?)$")
    private val nameSuffix = Regex("(?:经理|主任|老师|医生|同学|师傅|教授|女士|先生|总|律师)$")
    private val placeSuffix = Regex("(?:公园|机场|火车站|广场|车站|大学|酒店|路口|门口|门|站|区|路|市|厅|楼)$")

    // The speaker may repeat a whole clause, or replace only its final argument.
    private const val dimension = "(?:[0-9]+(?:[.][0-9]+)?|[零〇一二三四五六七八九十百两]+)(?:厘米|毫米|米|公分)(?:[零一二三四五六七八九]+)?"
    private val dimensions = Regex("^([^，。！？不没别]{0,15})(长|宽|高)($dimension)$sep(?:不对|说错了|口误)$sep\\3是(长|宽|高)$sep\\2是?($dimension)([，,。！？?]?.*)$")
    private val complete = Regex("^(我|我们)(?:已经|已)(?:处理过了|完成了它|处理了它|把它处理好了|把它完成了|完成它了)([。！]?)$")
    private val implicitObject = Regex("^(我|我们)(?:已经|已)(?:处理好|处理完|完成|办好)了[。！]?$")

    private val directRequest = Regex("^(?:请问[，, ]*)?(?:您|你)?(?:能否|能不能|可否|可以|可不可以).{2,64}[？?]$")
    private val literalRequest = Regex("^(?:请问[，, ]*)?(您|你)(?:是否有可能|有没有可能|有可能|能够|是否能够|是否可以)" +
        "(帮我|为我|把|将|提供|确认|安排|告诉我|发给我)([^，,。！？?]{1,56})(?:吗|么)[？?]$")
    private val literalNotify = Regex("^(我|我们)(会|将)(提前|及时|尽快|稍后)?(?:让|使)(你|您)(?:知道|知晓)([。！]?)$")

    // When the return leg elides the object of a rescheduling request, only
    // recover the explicitly stated object if the destination survived verbatim.
    private val reschedule = Regex("^(请(?:你|您)?|麻烦(?:你|您)?)?(?:把|将)([一-鿿A-Za-z0-9]{1,20}?)(?:改到|调到|移到|改至|调整到|调整至)([^，。！？；,?!]+)[。！]?$")
    private val missingObject = Regex("^(?:请(?:你|您)?|麻烦(?:你|您)?)?(改到|调到|移到|改至|调整到|调整至)([^，。！？；,?!]+)([。！]?)$")

    // A model paraphrase may retain the date yet omit what is being delivered or
    // weaken an explicit prerequisite. Flag it for review without hiding the result.
    private val deliveryDetails = Regex("这份|那份|这些|那些|材料|文件|报告|合同|发票|申请表|清单|报价单|签字|批准|审核|寄出|寄给|邮寄")
    private val prerequisite = Regex("才能|方可|才可以|才可")
    private val continuing = Regex("还在|还要|仍然|依然|仍|还(?=下雨|下雪|刮风|有雾)")
    private val softEnding = Regex("(?<![网酒书清氧贴歌])吧(?=[。！!？?]?$)")
    private val suggestion = Regex("要不(?:然)?咱们|不如|何不|建议|提议|要不要")
    private val sequential = Regex("先[^。！？\\n]{1,40}?(?:再|然后|之后|接着)")
    private val physicalDetails = Regex("钥匙|钱包|门卡|身份证|护照|车票|行李|充电器|雨伞|外套|手机|阳光|雨水|积雪")
    // A translation can invent a vehicle, turn a parcel into its carrier, or
    // change a container without altering a single digit. Compare in sentence
    // order, folding only interchangeable names. A mismatch only marks the row.
    private val concreteDetails = Regex(
        "公共汽车|公交车?|巴士|出租车|出租汽车|的士|网约车|长途汽车|大巴车?|客车|货车|卡车|送货车|快递车|" +
            "火车|高铁|动车|地铁|轻轨|电车|飞机|轮船|渡轮|自行车|单车|摩托车|快递|包裹|快件|" +
            "(?:[这那]|[这那]?[零〇一二三四五六七八九十百千万两0-9]+)[盆瓶箱罐桶包捆束袋筒支张把辆套盒盘杯]"
    )
    private fun details(text: String) = concreteDetails.findAll(text).map {
        when (val term = it.value) {
            "公共汽车", "公交", "巴士" -> "公交车"
            "的士", "出租汽车" -> "出租车"
            "自行车" -> "单车"
            "大巴车" -> "大巴"
            "快递", "快件" -> "包裹"
            else -> term
        }
    }.toList()

    // For an otherwise identical command, compare the noun between 把/给 and
    // the unchanged action. This also catches objects outside the known vocabulary.
    private fun changedObject(source: String, translated: String): Boolean {
        val prefix = source.commonPrefixWith(translated)
        val marker = prefix.indexOfLast { it in "把将给替" }
        if (marker < 0) return false
        val a = source.substring(marker + 1)
        val b = translated.substring(marker + 1)
        val action = a.commonSuffixWith(b)
        if (action.length < 2 || action[0] !in '一'..'鿿' || action[1] !in '一'..'鿿')
            return false
        val first = a.dropLast(action.length)
        val second = b.dropLast(action.length)
        if (first.length !in 1..10 || second.length !in 1..10 || first in second || second in first ||
            first.any { it !in '一'..'鿿' } || second.any { it !in '一'..'鿿' }) return false
        return !concreteDetails.matches(first) || !concreteDetails.matches(second) ||
            details(first) != details(second)
    }

    private const val destination = "(?:家|公司|机场|酒店|医院|车站|学校|办公室|火车站|高铁站|地铁站|会场|教室|宿舍|餐厅|公园|门口|楼下)"
    private val arrival = Regex("到达|抵达|到(?:站|校|岗|$destination)了")
    private const val traveler = "([我他她]们?)"
    private val arrived = Regex("^${traveler}(?:已经|已|刚刚|刚)?(?:回到|到达|抵达|到)($destination)了([。！!]?)$")
    private val located = Regex("^${traveler}(?:现在|已经|已)?在($destination)了?([。！!]?)$")
    private val stops = Regex("[。！？!?\\n]")
    private val negativeInstruction = Regex("^(请)?(先|暂时)?(?:不要|别)(发(?:送)?|转发|提交|删除|取消|付款|出发|离开|走)([。！!]?)$")

    // Compare the action and its timing before treating 别 and 不要 as equivalent.
    // This normalization is never applied to the displayed model output.
    private fun instruction(text: String) = negativeInstruction.matchEntire(text)?.destructured?.let {
        (polite, time, action, end) -> polite + time + action.replace("发送", "发") + end
    }

    private fun boundaries(text: String) = stops.findAll(text).map { it.range.last }.toList()
    private fun aligned(source: String, result: String): List<Pair<String,String>>? {
        val a = boundaries(source)
        val b = boundaries(result)
        if (a.size != b.size || a.indices.any { source[a[it]] != result[b[it]] }) return null
        if (a.isEmpty()) return listOf(source to result)
        var x = 0
        var y = 0
        return buildList {
            for (i in a.indices) {
                add(source.substring(x, a[i] + 1) to result.substring(y, b[i] + 1))
                x = a[i] + 1
                y = b[i] + 1
            }
            if (x < source.length || y < result.length) add(source.substring(x) to result.substring(y))
        }
    }

    fun needsReview(source: String, translated: String): Boolean {
        if (source == translated) return false
        if (DictationIntent.scopeChanged(source, translated)) return true
        if (DictationContext.extraText(source, translated) || DictationContext.addedEnglish(source, translated)) return true
        if (DictationReviewScope.notationOnly(source, translated) && !verbatim.containsMatchIn(source)) return false
        if (source.any(Char::isDigit) && DictationContext.amountsChanged(source, translated)) return true
        val pairs = aligned(source, translated) ?: return true
        return pairs.any { (a, b) ->
            if (a == b) return@any false
            val original = instruction(a)
            val proposed = instruction(b)
            if (original != null || proposed != null) return@any original != proposed
            a.isBlank() || b.isBlank() || HyRewrite.checked(a, b) != b ||
                DictationIntent.changed(a, b) || omittedDetail(a, b) ||
                DictationReviewScope.changed(a, b)
        }
    }

    fun omittedDetail(source: String, translated: String): Boolean {
        if (source == translated) return false
        if (prerequisite.containsMatchIn(source) && !prerequisite.containsMatchIn(translated)) return true
        if (continuing.containsMatchIn(source) && !continuing.containsMatchIn(translated)) return true
        if (softEnding.containsMatchIn(source) && !softEnding.containsMatchIn(translated) &&
            !suggestion.containsMatchIn(translated)) return true
        if (sequential.containsMatchIn(source) && !sequential.containsMatchIn(translated)) return true
        if (arrival.containsMatchIn(source) && !arrival.containsMatchIn(translated)) return true
        if (details(source) != details(translated) || changedObject(source, translated)) return true
        if (physicalDetails.findAll(source).any { it.value !in translated }) return true
        return deliveryDetails.findAll(source).any { it.value !in translated }
    }

    fun backTranslation(source: String, translated: String): String {
        if (source == translated || verbatim.containsMatchIn(source)) return translated
        val pairs = aligned(source, translated)
        if (pairs != null && pairs.size > 1) {
            return pairs.joinToString("") { (a,b) -> if (a == b) b else polish(a,b) }
        }
        if (pairs == null && (stops.findAll(source).take(2).count() > 1 ||
            stops.findAll(translated).take(2).count() > 1)) return translated
        return polish(source, translated)
    }

    private fun polish(source: String, translated: String): String {
        DictationIntent.restoreAction(source, translated)?.let { return it }
        // Arrival is an event. Keep this sentence only when the return leg
        // reduced it to a location with the same speaker, place and ending.
        if ('到' in source || "抵达" in source) {
            val event = arrived.matchEntire(source)
            if (event != null && event.groupValues.drop(1) == located.matchEntire(translated)?.groupValues?.drop(1))
                return source
        }
        // An invitation often comes back as a command. Restore only the particle
        // when every translated character matches. Keep disputed translations visible.
        if ('吧' in source && !verbatim.containsMatchIn(source)) {
            val body = source.trimEnd('。', '！', '!')
            val result = translated.trimEnd('。', '！', '!')
            if (body.endsWith('吧') && body.length > 2 && body.dropLast(1) == result &&
                softEnding.containsMatchIn(body)) return result + "吧" + source.substring(body.length)
        }
        if (('把' in source || '将' in source) && !verbatim.containsMatchIn(source)) {
            val original = reschedule.matchEntire(source)
            val back = missingObject.matchEntire(translated)
            if (original != null && back != null && original.groupValues[3] == back.groupValues[2] &&
                !disputed.containsMatchIn(original.groupValues[2])) {
                val restored = original.groupValues[1] + "将" + original.groupValues[2] +
                    back.groupValues[1] + back.groupValues[2] + back.groupValues[3]
                if (facts(source) == facts(restored)) return restored
            }
        }
        val original = implicitObject.matchEntire(source)
        if (original != null) {
            val m = complete.matchEntire(translated) ?: return translated
            if (m.groupValues[1] == original.groupValues[1])
                return m.groupValues[1] + "已处理完毕" + m.groupValues[2]
        }
        if (directRequest.matches(source)) {
            literalRequest.matchEntire(translated)?.destructured?.let { (person, verb, task) ->
                val request = source.removePrefix("请问").trimStart('，', ',', ' ')
                if (request.startsWith(person) && request.dropLast(1).removeSuffix("吗").endsWith(verb + task) &&
                    disputed.find(task) == null && facts(source) == facts(person + "能否" + verb + task))
                    return person + "能否" + verb + task + "？"
            }
        }
        if ("通知" in source) {
            literalNotify.matchEntire(translated)?.destructured?.let { (who, modal, whenTo, whom, end) ->
                val result = who + modal + whenTo + "通知" + whom
                if (source.trimEnd('。', '！') == result) return result + end
            }
        }
        return translated
    }

    private fun correct(source: String): String {
        dimensions.matchEntire(source)?.groupValues?.let { g ->
            if (g[2] != g[4] && g[3] != g[5] && !marker.containsMatchIn(g[6])) {
                val suffix = g[6].trimStart('，', ',', ' ')
                val stop = if (suffix.isEmpty() || suffix.first() in "。！？?") "" else "，"
                return g[1] + g[2] + g[5] + "，" + g[4] + g[3] + stop + suffix
            }
        }
        val hit = repair.find(source) ?: return source
        val before = source.take(hit.range.first).trimEnd('，',',','。',' ')
        val after = source.drop(hit.range.last + 1)
        if (after.isBlank() || before.isEmpty() || marker.containsMatchIn(before) ||
            marker.containsMatchIn(after) || disputed.containsMatchIn(before + after)) return source
        val context = before.take((before.indexOfLast { it in "，,。；\n" } + 1))
        val last = before.drop(context.length)
        if (last.isBlank()) return source
        if (before.length + after.length > 148) return source
        val simple = SpeechEditor.local(before+"，不对，"+after, false)
        if ("不对" !in simple && simple != before) return simple
        repeatedClause.matchEntire(last)?.let {
            val stem = it.groupValues[1]
            if (after.startsWith(stem) && after.length > stem.length + 1 &&
                !after.startsWith(last) && !it.groupValues[2].contains("然后") &&
                DictationSpans.validReplacement(after)) return context + after
        }
        val (verb, old) = address.matchEntire(last)?.destructured ?: return source
        val (new, end) = replacement.matchEntire(after)?.destructured ?: return source
        fun sameSuffix(pattern: Regex) = pattern.find(old)?.value?.let { new.endsWith(it) } == true
        if (old == new || new.startsWith("的") || new.startsWith("我") || new.startsWith("你")) return source
        if (sameSuffix(nameSuffix) || sameSuffix(placeSuffix) ||
            (old.length == 2 && new.length == 2 && old.first() in "小老" && new.first() in "小老")) {
            return context + verb + new + end
        }
        return source
    }

    private val openings = listOf(
        Regex("$lead(?:嗯，?)?(?:我|我们)(?:这边)?(?:主要是|就是)?想(?:跟|向)(您|你)(?:这边)?(?:了解一下|咨询一下|请问一下|$ask)$sep(?=.{3})") to "请问，",
        Regex("$lead(?:我|我们)(?:这边)?(?:就是|主要是)?想问一下$sep(?:就是$sep)?(?=这个|这份|明天|今天|下周|咱们|我们|您|你|能否|能不能|是否|几点|什么时候)") to "请问，",
        Regex("$lead(?:我|我们)(?:这边)?(?:想|准备)(?:跟|和|向)(大家|各位)(?:先)?(?:简单)?(?:汇报一下|介绍一下|说一下|同步一下)(?:目前|现在)?的?(?:这个)?(项目|工作|活动|会议)的?(进展|情况|安排|计划)$sep(?=.{4})") to "$1，$2$3如下：",
        Regex("$lead(我|我们)(?:这边)?(?:刚刚|刚才)(?:已经)?(?:把|将)(这份|这张|这批|相关)?(报告|材料|文件|数据|合同|表格|方案)(?:给)?(整理|核对|检查|修改|审核)(?:完了|好了)(?=[，,。！]|$)") to "$1刚完成$2$3的$4",
        Regex("$lead(?:我|我们)(?:这边)?(?:就是|主要是)?想(?:麻烦|请)(你|您)(?:这边)?(?:帮忙|帮我)?(?:抽个空|找个时间)(?=核对|确认|查看|回复|联系|把|帮忙)") to "请$1抽空",
        Regex("$lead(?:我这边|我)?想(?:跟|和)(大家|各位)(?:简单)?(?:说一下|讲一下)(?:关于)?(明天|今天|下周|本周|这次)的?(安排|计划|工作|进展)[，,。 ]+(?=.{3})") to "$1，$2的$3如下：",
        Regex("$lead(?:我这边|我)(?:就是|主要是)?想(?:跟|向)(你|您)(?:请教一下|打听一下|咨询一下)$sep(?=.{3})") to "请问，",
        Regex("$lead(?:我个人|我)的?建议(?:的话|呢)?[，, ]*(?:就是|是说|是)[，, ]*(?=我们|咱们|可以|先|明天|暂时|尽量)") to "我建议",
        Regex("$lead(?:我想|我就是想|想)(?:麻烦|请)(你|您)(?:帮忙|帮我)?(?:把|将)(这份|那个|这个|这张)(文件|材料|报告|表格|合同|方案)(?:给我发一下|发我一下|发给我一下|给我发过来)(?=[，。！？]|$)") to "请$1把$2$3发给我",
        Regex("$lead(?:我这边|我)?(?:有个问题|有一个问题|有件事)(?:想|想要)(?:请教|问)(?:一下)?(?:你|您)?$sep(?=.{4})") to "请问，",
        Regex("$lead(?:我|我们)(?:这边)?(?:想|准备)?(?:跟|和)(你|您|大家)确认一下$sep(?=.{4})") to "想向$1确认：",
        Regex("$lead(?:我|我们)(?:这边)?(?:想|需要)(?:跟|和)(大家|各位)(?:简单)?(?:同步一下|说一说|讲一讲)(?:这个|那个)?(安排|计划|进展|情况)$sep(?=.{4})") to "$1，$2如下：",
        Regex("$lead(?:我个人|我)(?:感觉[吧呢]|觉得[吧呢]?)[，, ]*(?=咱们|我们|这个方案|这件事|这次|目前|可以|应该|如果)") to "我认为",
        Regex("$lead(?:就|就是说)?(?:关于)?(这个项目|这个方案|这件事|这个问题|这份报告)(?:这块儿?|的话|嘛|呢)[，, ]*(?=我|我们|目前|现在|建议|还|已经|暂时|需要)") to "关于$1，",
        Regex("$lead(?:那个$sep|嗯$sep|呃$sep|就是$sep|然后呢$sep){0,3}(?:我这边$sep)?(?:我)?(?:想|想要|就是想)(?:跟大家|和大家|跟各位|给大家)(?:说一下|说一声|通知一下|讲一下)$sep(?=.{4})") to "各位，",
        Regex("$lead(?:我这边|我)?(?:想跟你说一下|想和你说一下|想跟您说一下|跟你说一声|跟您说一声)$sep(?=.{5})") to "",
        Regex("$lead(?:我这边|我)?(?:就)?(?:想|想要)(?:问一下|$ask|请问一下|咨询一下)$sep(?=.{2})") to "请问，",
        Regex("$lead(?:我这边|我)?(?:想|还想)?麻烦(你|您)(?:这边)?$sep(?:帮忙)?(?=.{3})") to "麻烦$1",
        Regex("$lead(?:你|您)(?:这边)?(?:能否|能不能|可不可以)(?:帮我|帮忙)(?=.{3})") to "能否帮我",
        Regex("$lead(?:我这边|我)(?:想)?(?:跟大家|跟各位|向大家|向各位)(?:汇报一下|同步一下|简单汇报一下)(?:这个|一下)?(?:目前的|现在的)?(?:进度|情况)$sep(?=.{3})") to "进展如下：",
        Regex("$lead(?:这个|这次的|这次)?(?:事情|情况)(?:呢|啊)?$sep(?:其实)?(?:就是|是这样(?:子)?的)$sep(?=.{4})") to "情况如下："
    )
    private val filler = Regex("$lead(?:嗯+|呃+|额|那个[，, ]+|就是说[，, ]+|然后呢|就是[，, ]+)$sep(?=我|今天|明天|这次|我们|请|麻烦|现在|想|关于|下午|早上|刚才|如果)")
    private val hesitation = Regex("([，,。])\\s*(?:呃+|嗯+|那个|就是说|然后呢|怎么说呢|这个嘛|就是)[，,。 ]+(?=[一-鿿])")
    private val conditionalPause = Regex("否则[，,] *(?:呃+|嗯+)[，,] *(?=就)")
    private val transitions = listOf(
        Regex("^(麻烦[你您])就是(?=把[这那](?!.*[不别没勿])[一-鿿]{2,10}(?:发|转|交|寄)给我(?:一下)?[。！]?$)") to "$1",
        Regex("^(我|我们)(?:这边)?(?:有个建议|的建议)(?:呢)?[，, ]*(?:就是|是)[，, ]*(?=我们|大家|咱们|先|最好|可以|暂时|不要|别)") to "$1建议",
        Regex("(我|我们)(?:这边)?(?:现在|目前)没有办法(?=参加|确定|确认|提供|解决|安排)") to "$1目前无法",
        Regex("(?:要是|如果)(你|您)(?:这边)?(?:有时间|有空|方便)(?:的话)?[，, ]*(?=能不能|能否|麻烦|请|帮我|可以)") to "如果$1方便，",
        Regex("([，,])(?:然后呢|然后|还有就是)[，, ]*(?=咱们|大家|麻烦|请|我会|我们会|还得|我们需要)") to "。",
        Regex("(^|[，,。])(?:如果|要是)?有(?:什么)?问题(?:的话)?[，, ]*(?:就)?(可以|请)?(随时)?(?:跟|和)我联系(?=[，,。！]|$)") to "$1如有问题，$2$3联系我",
        Regex("([，,。])(?:然后|接下来)?(?:要是|如果)(还)?有(?:什么)?(其他)?(问题|疑问)(?:的话)?[，, ]*(?=请|可以|麻烦|随时)") to "$1如$2有$3$4，",
        Regex("(你|您)(?:这边)?(?:看一下|看下)(?:能不能|可不可以)(?=把|给|帮|再|先|安排|确认|提供)") to "$1看能否",
        Regex("(麻烦|请)(你|您)(?:这边)?(?:帮我|帮忙)?(再)?确认一下[，, ]*(?=是否|有没有|能不能|具体|时间|地点|下周|今天|明天)") to "请$2$3确认",
        Regex("(我|我们)(?:这边)?(想|需要)(再)?(?:跟|向)(您|你)(确认|核实)一下[，, ]*(?=这个|这份|时间|地点|会议|明天|是否)") to "$1$2$3向$4$5",
        Regex("(?:稍微|稍稍)?(?:等一会儿|等会儿|等一下)[，, ]*(?=我会|我再|我把|我们会|我们再)") to "稍后",
        Regex("(我|我们)(?:这边)?(?:弄好|搞定|处理好|处理完)(?:了)?(?:之后|以后)[，, ]*(?=再|就|会)") to "$1处理完后",
        Regex("(我|我们)(?:这边)?(?:会)?尽快(?:给|向)(你|您)(?:一个|个)(?:答复|回复)") to "$1会尽快回复$2",
        Regex("我觉得吧[，, ]*(?=这个|这件|我们|可以|还是|可能)") to "我认为，",
        Regex("还是得再考虑考虑(?=[，。！？,]|$)") to "仍需进一步考虑",
        Regex("(这件事|这个问题|这个方案)(?:儿)?[，, ]*咱们再商量商量") to "$1，我们再讨论",
        Regex("麻烦(你|您)抽个空(?=核对|确认|查看|回复|联系)") to "请$1抽空",
        Regex("等(我|我们)这边(?:都)?确认好了[，, ]*再(?=通知|联系|回复|发给)") to "待$1确认后再",
        Regex("(?:我这边|我)(?:到时候)?会提前跟(你|您)说一声(?=[，。！？,]|$)") to "我会提前通知$1",
        Regex("([，,。])(?:然后呢|然后|还有就是|再就是)[，, ]*(?=第二[，、]|第三[，、]|最后[，、])") to "。",
        Regex("(我|我们)(?:这边)?(?:现在|目前)是?正在(?=处理|整理|核对|确认|准备|跟进|检查)") to "$1正在",
        Regex("(麻烦|请)(你|您)(?:这边)?(?:帮我|帮忙)(?:核对一下|核对下)(?=这个|这份|数据|时间|金额|地址)") to "请$2帮我核对",
        Regex("(我|我们)(?:这边)?(?:到时候|回头)会(?:把|将)([^，。！？]{1,12})(?:给你发过去|发给你一下|给你发一下)") to "$1届时会把$2发给你",
        Regex("([，,])(?:然后呢|然后)[，, ]*(?=请|麻烦|希望|还需|另外|最后)") to "。",
        Regex("([，,。])(?:这个|那个|就是说|然后呢)[，, ]+(?=目前|我会|我们|请|麻烦|还需要|已经)") to "$1",
        Regex("([，,])(?:然后|接下来)(?:呢|的话)?[，, ]*(?=我会|我们会|麻烦|请大家|请您|还需要|希望大家)") to "。",
        Regex("(?:如果|要是)(?:这边)?方便的话[，, ]*(?=能否|请|麻烦|可以|能不能)") to "如果方便，",
        Regex("(你|您)(?:这边)?(?:能不能|可不可以)(?=把|给我|发|帮|抽|提供|安排|确认|再|尽快)") to "$1能否",
        Regex("(?:麻烦|请)(你|您)(?:这边)?(?:帮忙)?确认一下(?=这个|这份|明天|具体|时间|地点|是否)") to "请$1确认",
        Regex("尽快(?:把这个事儿|把这件事情|把这个事情)(?:处理一下|处理好)") to "尽快处理此事",
        Regex("到时候[，, ]*(?=我会|我们会|请各位|麻烦您)") to "届时",
        Regex("([我你您他她]|我们)(?:这边)?(?:弄完|搞完)(?:之后|以后|了以后)(?=再|就|会|请)") to "$1处理完后",
        Regex("(?:开完会之后|开完会以后|会议结束以后)(?=再|我|请|就|麻烦)") to "会后",
        Regex("([，,。])(?:还有一个事儿|还有一件事情|另外还有一点)(?:就是|是)[，, ]*(?=.{3})") to "$1另外，",
        Regex("这个事儿(?=我|我们|已经|需要|还|就)") to "这件事",
        Regex("([，,。])(?:然后呢|然后就是说|然后的话|然后就是|然后)[，, ]*(?=再|接着|我们|我会|请|麻烦|还要|需要|另外|还有|最后|希望)") to "$1",
        Regex("(如果|要是)([^，。？！]{2,18})的话[，, ]*(?=就|那就|请|麻烦|可以|我|我们|你|您)") to "如果$2，",
        Regex("(?:有空的时候|有时间的时候)(?=麻烦|请|帮|看|给|发|回复)") to "有空时",
        Regex("(我|你|您|我们|他们)这边(?=目前|已经|计划|准备|想|需要|收到|可以|会|预计|负责|打算|暂时)") to "$1",
        Regex("由于([^，。？！]{2,22})的原因[，, ]+(?=[一-鿿])") to "由于$1，",
        Regex("(?:因为|由于)([^，。？！]{2,22})的缘故(?=[，,])") to "由于$1",
        Regex("我个人(?:是)?觉得(?=.{4})") to "我认为",
        Regex("我是这么想的[，,。 ]+(?=.{4})") to "我的想法是：",
        Regex("咱们(?=可以|需要|应该|明天|今天|先|还是|再|一起|得)") to "我们",
        Regex("这会儿(?=在|有|没|还|可|正)") to "现在",
        Regex("回头(?=我会|我再|我把|发给)") to "稍后",
        Regex("尽快给我个答复") to "尽快回复我",
        Regex("([一-鿿]{2,8})这块儿[，, ]*(?=目前|已经|暂时|还没|需要)") to "$1方面，",
        Regex("([一-鿿]{2,8})这件事儿") to "$1这件事",
        Regex("到时候(?=再|记得|大家)") to "届时",
        Regex("(?:目前呢|现在呢)[，, ]*(?=我|我们|已经|还有|需要|项目)") to "目前，",
        Regex("([一-鿿]{2,8})的话[，, ]*(?=目前已经|目前还|目前是|已经完成|已经处理)") to "$1，",
        Regex("给大家说一下(?=进度|安排|情况)") to "向大家说明",
        Regex("(?:帮我|帮忙)(?:看一看|看一下)(?=这个|这份|这段|这张|这笔|附件|文档|文件|报告|合同|方案)") to "帮我查看",
        Regex("发给我一下|发一下给我|给我发过来一下") to "发给我",
        Regex("发给你一下|发一下给你") to "发给你",
        Regex("回复我一下|给我回个消息") to "回复我",
        Regex("(?:跟我说一声|跟我说一下|跟我讲一下|跟我讲一声)(?=[，。！？,]|$)") to "告诉我",
        Regex("(?:这件事情|这个事情)(?=我|我们|请|已经|需要|就|还|[，。])") to "这件事",
        Regex("到时候[，, ]*(?=我再|我会|请大家|我们再)") to "届时",
        Regex("完了以后(?=再|请|我|就|记得)") to "完后",
        Regex("弄好了(?=[，。]|$)") to "处理好了",
        Regex("弄完了(?=[，。]|$)") to "处理完了",
        Regex("搞定了(?=[，。]|$)") to "完成了",
        Regex("(?:然后)?(?:还有就是|再一个就是)[，, ]*") to "另外，",
        Regex("所以呢[，, ]*") to "因此，",
        Regex("但是呢[，, ]*") to "但是，",
    )
    private val ending = Regex("(?<=通知我|回复我|给我|完成|参加|确认|查收|查看|开会|处理|联系我|告诉我|谢谢)(?:哈|啊|啦)(?=[。！]?$)")
    private val repeat = Regex("(我觉得|我们可以|我认为|我想|我准备|我会|我这边|麻烦你|麻烦您|请大家)[，,。 ]+\\1")
    private fun facts(s: String) = protectedFacts.findAll(s.replace("可不可以", "能否")
        .replace("能不能", "能否").replace("没有办法", "无法"))
        .map { it.value }.toList()

    fun preserve(source: String): Boolean =
        source.length !in 4..512 || verbatim.containsMatchIn(source) ||
            DictationIntent.preserve(source) || VoiceRulePunctuator.hasSpokenCommands(source)

    fun suggest(source: String, punctuation: Boolean): String =
        if (preserve(source)) source else suggestChecked(source, punctuation)

    fun suggestChecked(source: String, punctuation: Boolean): String {
        val input = if ("否则" in source && !marker.containsMatchIn(source) &&
            !DictationRepair.disallow(source) && SpeechEditGuard.allow(source)) {
            conditionalPause.replace(source, "否则")
        } else source
        val local = SpeechEditor.local(input, punctuation)
        // An incomplete list must not become an unsolicited filler-only rewrite.
        if (punctuation && '\n' !in local && DictationSpans.hasListHeader(source)) return source
        val base = if (local == source && marker.containsMatchIn(source)) correct(source) else local
        if (base.length > 512 || marker.containsMatchIn(base) || '\n' in base) return base
        var draft = filler.replace(base,"").replace(hesitation,"$1").replace(repeat,"$1")
        if (draft.startsWith("就是我想") || draft.startsWith("就是我这边")) draft = draft.drop(2)
        for ((pattern, value) in openings) draft = pattern.replace(draft, value)
        for ((pattern, value) in transitions) draft = pattern.replace(draft, value)
        if ("怎么算钱" in draft) draft = VoiceFeeQuestion.polish(draft, punctuation)
        draft = ending.replace(draft, "").trim()
        if (punctuation && draft.startsWith("请问，") && draft.none { it in "。！？?!；" }) draft += "？"
        if (draft == base || draft.isEmpty()) return base
        if (!punctuation && source.none { it in "，：。" }) draft = draft.replace('，',' ').replace('：',' ').replace('。',' ').trim()
        if (facts(base) != facts(draft)) return base
        if (draft.startsWith("请问") || draft.startsWith("能否")) {
            if (punctuation && draft.endsWith('。') && draft.count { it in "。！？" } == 1)
                return draft.dropLast(1) + "？"
        }
        return draft
    }
}
