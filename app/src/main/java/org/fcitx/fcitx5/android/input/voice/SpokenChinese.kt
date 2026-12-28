// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Edit a dictation, never the surrounding editor. Keep uncertainties and requests as such. */
internal object SpokenChinese {
    private val verbatim = Regex("照着念|原话|原文|照抄|逐字|照读|不要改|别改|不要整理|保留原|读作|念作|怎么写|这句话|这几个字|这段话|口头禅|[“”‘’「」『』\"<>]|https?://|www\\.|[\\u0060@]|(?:他|她|老师|同事|朋友)(?:说|问)|我说过")
    private const val sep = "[，,。；、\\s]*"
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

    fun backTranslation(source: String, translated: String): String {
        val original = implicitObject.matchEntire(source) ?: return translated
        val m = complete.matchEntire(translated) ?: return translated
        if (m.groupValues[1] != original.groupValues[1]) return translated
        return m.groupValues[1] + "已处理完毕" + m.groupValues[2]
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
                !after.startsWith(last) && !it.groupValues[2].contains("然后")) return context + after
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
        Regex("$lead(?:我这边|我)?想(?:跟|和)(大家|各位)(?:简单)?(?:说一下|讲一下)(?:关于)?(明天|今天|下周|本周|这次)的?(安排|计划|工作|进展)[，,。 ]+(?=.{3})") to "$1，$2的$3如下：",
        Regex("$lead(?:我这边|我)(?:就是|主要是)?想(?:跟|向)(你|您)(?:请教一下|打听一下|咨询一下)$sep(?=.{3})") to "请问，",
        Regex("$lead(?:我个人|我)的?建议(?:的话|呢)?[，, ]*(?:就是|是说|是)[，, ]*(?=我们|咱们|可以|先|明天|暂时|尽量)") to "我建议",
        Regex("$lead(?:我想|我就是想|想)(?:麻烦|请)(你|您)(?:帮忙|帮我)?(?:把|将)(这份|那个|这个|这张)(文件|材料|报告|表格|合同|方案)(?:给我发一下|发我一下|发给我一下|给我发过来)(?=[，。！？]|$)") to "请$1把$2$3发给我",
        Regex("$lead(?:我这边|我)?(?:有个问题|有一个问题|有件事)(?:想|想要)(?:请教|问)(?:一下)?(?:你|您)?$sep(?=.{4})") to "请问，",
        Regex("$lead(?:我|我们)(?:这边)?(?:想|准备)?(?:跟|和)(你|您|大家)确认一下$sep(?=.{4})") to "想向$1确认：",
        Regex("$lead(?:我|我们)(?:这边)?(?:想|需要)(?:跟|和)(大家|各位)(?:简单)?(?:同步一下|说一说|讲一讲)(?:这个|那个)?(安排|计划|进展|情况)$sep(?=.{4})") to "$1，$2如下：",
        Regex("$lead(?:我个人|我)(?:感觉|觉得)(?:吧|呢)?[，, ]*(?=咱们|我们|这个方案|这件事|这次|目前|还是|可以|应该|如果)") to "我认为",
        Regex("$lead(?:就|就是说)?(?:关于)?(这个项目|这个方案|这件事|这个问题|这份报告)(?:这块儿?|的话|嘛|呢)[，, ]*(?=我|我们|目前|现在|建议|还|已经|暂时|需要)") to "关于$1，",
        Regex("$lead(?:那个$sep|嗯$sep|呃$sep|就是$sep|然后呢$sep){0,3}(?:我这边$sep)?(?:我)?(?:想|想要|就是想)(?:跟大家|和大家|跟各位|给大家)(?:说一下|说一声|通知一下|讲一下)$sep(?=.{4})") to "各位，",
        Regex("$lead(?:我这边|我)?(?:想跟你说一下|想和你说一下|想跟您说一下|跟你说一声|跟您说一声)$sep(?=.{5})") to "",
        Regex("$lead(?:我这边|我)?(?:就)?(?:想|想要)(?:问一下|问问|请问一下|咨询一下)$sep(?=.{2})") to "请问，",
        Regex("$lead(?:我这边|我)?(?:想|还想)?麻烦(你|您)(?:这边)?$sep(?:帮忙)?(?=.{3})") to "麻烦$1",
        Regex("$lead(?:你|您)(?:这边)?(?:能否|能不能|可不可以)(?:帮我|帮忙)(?=.{3})") to "能否帮我",
        Regex("$lead(?:我这边|我)(?:想)?(?:跟大家|跟各位|向大家|向各位)(?:汇报一下|同步一下|简单汇报一下)(?:这个|一下)?(?:目前的|现在的)?(?:进度|情况)$sep(?=.{3})") to "进展如下：",
        Regex("$lead(?:这个|这次的|这次)?(?:事情|情况)(?:呢|啊)?$sep(?:其实)?(?:就是|是这样(?:子)?的)$sep(?=.{4})") to "情况如下："
    )
    private val filler = Regex("$lead(?:嗯+|呃+|额|那个[，, ]+|就是说|然后呢|就是[，, ]+)$sep(?=我|今天|明天|这次|我们|请|麻烦|现在|想|关于|下午|早上|刚才|如果)")
    private val hesitation = Regex("([，,。])\\s*(?:呃+|嗯+|那个|就是说|然后呢|怎么说呢|这个嘛|就是)[，,。 ]+(?=[一-鿿])")
    private val transitions = listOf(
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
        Regex("由于([^，。？！]{2,22})的原因[，, ]*") to "由于$1，",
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
    private fun facts(s: String) = protectedFacts.findAll(s.replace("可不可以", "能否").replace("能不能", "能否"))
        .map { it.value }.toList()

    fun suggest(source: String, punctuation: Boolean): String {
        if (source.length !in 4..512 || verbatim.containsMatchIn(source) ||
            VoiceRulePunctuator.hasSpokenCommands(source)) return source
        val local = SpeechEditor.local(source, punctuation)
        val base = if (local == source && marker.containsMatchIn(source)) correct(source) else local
        if (base.length > 512 || marker.containsMatchIn(base) || '\n' in base) return base
        var draft = filler.replace(base,"").replace(hesitation,"$1").replace(repeat,"$1")
        if (draft.startsWith("就是我想") || draft.startsWith("就是我这边")) draft = draft.drop(2)
        for ((pattern, value) in openings) draft = pattern.replace(draft, value)
        for ((pattern, value) in transitions) draft = pattern.replace(draft, value)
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
