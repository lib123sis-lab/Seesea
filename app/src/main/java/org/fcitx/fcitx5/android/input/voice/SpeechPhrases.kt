// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/**
 * Compose edits on short grammatical phrases after sentence-level repair.
 * Only the matched function words change. Names, amounts, arguments, sentence
 * order and negation must survive. No recovery of omitted subjects or objects.
 */
internal object SpeechPhrases {
    private const val pause = "[，, ]{0,3}"
    private const val boundary = "(^|[，, ])"
    private const val speaker = "(?:我们|咱们|你们|大家|他们|她们|您|我|你|他|她)"
    private const val action = "(?:帮|把|将|让|给|先|再|发|核|查|看|改|转|带|送|交|到|去|拿|写|问|做|找|说|等|整理|确认|告知|提醒|联系|处理|调整|检查|抽空|考虑|安排|完成|提供|参加|补充|补交|更新|审阅|签|收|买|留|过来|提前|尽快)"
    private const val intent = "(?:想|希望|准备|打算|建议|觉得|认为|考虑|需要|计划|预计|麻烦|请|尽量|尽快|要先|得先|先把|先去|先跟|先说|会把|再把|会再|会先|会尽|可以先|能不能|可不可以|方便|能否|是否)"
    private val guard = Regex("改成|说错|口误|更正|记错|不是.{1,16}[，,]是|写错|念错|称为|叫做|原话|保留|照读|原文|转述|歌词|台词|书名|人名|举例|例如|模仿|重复|口头禅|发音|怎么读|字样|个字|说过|告诉我说|问过|说的是|[。！？?!].|[：:；;“”「」\\n]")
    private val statedReason = Regex("(?:确认|核实|咨询|讨论|商量|说明|汇报|了解|请教)(?:一下|下)?的(?:原因|理由|目的|动机)")
    fun preserve(s: String) = "的" in s && statedReason.containsMatchIn(s)
    private val trigger = Regex("想了解一下|想请教一下|想咨询一下|想问问看|有有有|有个|有一|了一|些就|这里|那儿|呃|嗯|那个|那啥|然后|这个|就是说|就是|的话|这边|这里|呢|一下|一块|做个|做一个|进行|一下子|麻烦|能不能|可不可以|咱们|方便|有空|帮忙|我想|呃|那什么|想跟|想和|能否|就行了|就可以了|就好了|给|商量|到时候|打算|这边|推一推|有个|有一个|先把|再一个|再就是|所以说|搞清楚|弄清楚|给弄|跟你|跟您|感觉|问题是|原因是|我个人|我觉得|我目前|我现在|实际上|有点儿")
    private val opener = Regex("^(?:嗯+|呃+|那个什么|那个啥|那什么|那啥|那个|这个|就是(?:说)?|然后呢|怎么说呢|是这样的|这么说吧|怎么讲呢)$pause")
    // Consume 看 only as a tentative suffix, never as part of a verb such as 看病.
    private val tentative = Regex("^(?:我|我们)(?:是|就是)?想(?:跟您|跟你|向您|向你)?问问看[，, ]+(?=[一-鿿]{2})")
    private val askDirectly = Regex("^我(?:这边)?(?:其实)?(?:就是)?想(?:了解|咨询|请教)一下[，, ]+(?=.{2,}(?:吗|么|能否|是否|可不可以|能不能|什么时候|如何|怎么|哪里))")
    private val startsClause = Regex("^(?:其实|现在|目前|今天|明天|昨天|如果|要是|关于|麻烦|请问|请您|能不能|可不可以|不好意思|$speaker(?:这边|这里|呢|的话|现在|主要|个人|是想|其实|就是|最近|今天|刚才|要|想|先|准备|打算|觉得|认为|希望|可能|应该|需要|能不能|可不可以|能否|方便|有空))")
    private val literal = Regex("(?:听|说|讲|相信|传达|信|记住|理解|记得|转告|复述|听懂|学|翻译|写).{0,7}的话")
    private val repeatedVerb = Regex("(那边|这边|那里|这里|那儿|这儿|以前|家里|学校|公司|附近|过去|当时|曾经)有{3,5}(?=过|没有|什么|一些)")
    private val nounPause = Regex("(?<=[了着过些])(一些|几份|几件|几种|好多|不少|很多)就是(?=[一-鿿]{2,12}的(?:东西|事情|事儿|内容|问题|材料|信息|经历|人|地方|情况|故事))")
    private val namedObject = Regex("(有(?:一个|一种|一份|一件|一位|一条|个))([一-鿿]{2,5})\\2(?=叫作|叫做|叫|是|属于|位于|在这里|在那边|指的是)")
    private val cause = Regex("^所以说[，, ]*(?=我|咱们|大家|你|您|现在|目前|如果)")
    private val speakerFrames = listOf(
        Regex("^(?:就是|就是说)?$pause(我|我们)(?:这边)?(现在|目前)?(主要|只是)?(?:就是|是)?想(?:要)?(了解|知道|确认|核实)(?:一下|下)?$pause(?=我们|现在|这|那|今天|明天|如果|要是|有关|关于|到底|能不能|可不可以|什么时候|怎么|哪里|还有没有)") to "$1$2$3想$4，",
        Regex("${boundary}(所以说|所以|其实|然后|但是|不过)?$pause($speaker)(?:这边|这里|个人)?(?:的话)?(?:呢|啊)?(现在|目前|今天|明天|最近)?(主要|其实|可能|大概)?(?:就是说|就是|是)?(?!想[你我他她]|想家|想念)(?=$intent|还得|得先|还要|可能|大概|比较关心)") to "$1$2$3$4$5",
        Regex("${boundary}(我|我们)(现在|目前)?(比较|最|主要)?(关心|担心|在意)的(?:一个|个)?(?:问题|事情)(?:呢|吧)?$pause(?:就是(?:说)?|是)$pause(?=[一-鿿]{3})") to "$1$2$3$4$5的是，",
        Regex("${boundary}(我|我们)(现在|目前)?(?:这边)?(?:有个|有一个|有一件)(?:事儿|事情|事)(?:呢|啊)?[，, ]+(?:就是(?:说)?)?$pause(?=你看|您看|能不能|可不可以|麻烦|请|想麻烦)") to "$1",
        Regex("${boundary}(你|您)(?:看看|看)$pause(?:\\2)?(?:这边)?(?=能不能|可不可以|能否)") to "$1$2",
        Regex("${boundary}(我|我们)(现在|目前)?(主要)?想(?:跟|和)(您|你们|你)(?:说|讲)(?:一下|下)[，, ]+(?:就是(?:说)?)?$pause(?=我们|我|这|那|目前|今天|明天|关于|如果)") to "$1$2$3$4想告诉$5，",
        Regex("${boundary}($speaker)(?:这边|这里)?(?:呢|的话)(?:呢)?$pause(?=$intent)") to "$1$2",
        Regex("($speaker)(?:这边|这里)(?:呢)?$pause(?=$intent)") to "$1",
        Regex("${boundary}(我|我们)(现在|目前)?(?:就是想要|是想要|就是想|是想)(?=跟|和|请|麻烦|问|确认|说|讲|了解|咨询|让|把|先|提醒|知道)") to "$1$2想",
        Regex("${boundary}(我|我们)(?:个人)?(?:的话)?(?:呢|吧)?$pause(?:想|想要)(?:跟|和|给)(您|你们|你|大家)(确认|核实|商量|沟通|说明|请教|咨询|讨论|汇报)(?:一下|下)(?:呢)?[，, ]+(?:就是(?:说)?)?$pause(?=我们|我|你|您|这|那|今天|明天|下周|昨天|刚才|目前|有关|关于|周|如果)") to "$1$2想跟$3$4，",
        Regex("${boundary}(我|我们)(?:的)?(?:个人)?(?:看法|想法|观点|意见)(?:呢|吧)?$pause(?:就是(?:说)?|是)$pause(?=这|那|其实|如果|要是|先|最好|应该|可能|可以|需要|$speaker)") to "$1$2认为，"
    )
    private val courtesy = listOf(
        Regex("${boundary}(您|你们|你)(?:能不能|可不可以|能否)(?:麻烦|请)\\2(?=$action)") to "$1能否请$2",
        Regex("${boundary}(?:我想|想|我想要|我就是想)?(麻烦|请)(?:一下|下)?(您|你们|你)(?:这边|这里)?(?:能不能|可不可以)$pause(?=$action)") to "$1$3能否",
        Regex("${boundary}(?:我想|想|我想要|我就是想)(麻烦|请)(?:一下|下)?(您|你们|你)(?:这边|这里)?$pause(?=$action)") to "$1$2$3",
        Regex("${boundary}(麻烦|请)(?:一下|下)(您|你们|你)$pause(?=$action)") to "$1$2$3",
        Regex("${boundary}(如果|要是)?(您|你们|你)?(有时间|方便|有空|来得及|没问题|可以|不忙|有机会)的话(?:呢)?$pause(?:那就|就)?(?=麻烦|请|能不能|可不可以|能否|您|你|帮|把|给|先|再|咱们|我们)") to "$1如果$3$4，",
        Regex("${boundary}(您|你们|你|大家|咱们|我们)?(?:这边)?(?:能不能|可不可以)(?:麻烦|请)(您|你们|你)?(?=$action)") to "$1$2能否请$3",
        Regex("${boundary}(您|你们|你|大家|咱们|我们)?(?:这边)?(?:能不能|可不可以)(?=帮|麻烦|请|尽快|提供|抽空|核实|考虑|安排|提前|联系|处理)") to "$1$2能否",
        Regex("(麻烦|请)(您|你们|你)(?:这边|这里)(?=$action)") to "$1$2",
        Regex("(麻烦|请)(您|你们|你)?(?:帮忙|帮我)(?:给我|来帮我)(?=看|查|找|安排|确认|问|检查)") to "$1$2帮我"
    )
    private const val work = "(?:核实|核对|确认|沟通|审核|检查|整理|汇总|补充|说明|分析|梳理|比较|对比|评估|处理|讨论|跟进|优化|更新|调整|修改|修订|校对|排查|统计|测试|复核|汇报|反馈|登记|总结|审查|验证|协调|安排)"
    private val nominal = Regex("(?:进行一个|进行一下|做一个|做一下|做个)($work)(?=[，,。？?]|$|再|以后|之后|然后|就|并且|并将|以便)")
    private val perform = Regex("(先|再|需要|可以|应该|能否|帮我|麻烦您|麻烦你)进行($work)(?=[，,。？?]|$|之后|以后|然后)")
    private val nominalSignal = Regex("进行|做一|做个")
    private val next = Regex("(?<=[一-鿿])然后(?:呢)?(?=再|我们再|你再|我再|大家再)")
    private val later = Regex("(?<=[一-鿿])然后(?:呢)?(?=我们|大家|你们|他们|你就|我就|我会|关于|请|麻烦|需要|还要|如果)")
    private val defer = Regex("(?:再)?往后推一推(?=[，,。？?]|$|再|吧|才|几天|一[天个周])")
    private val status = Regex("^(现在|目前)这个情况(?:的话|呢|吧)$pause(我|我们)(?:个人)?(?:觉得|认为)$pause")
    private val progress = Regex("^(所以说|所以)?(我|我们)(?:这边|这里)(?:呢|的话)?(?:就是|是)?(想要|想|希望|准备|计划|需要)")
    private val opinionTopic = Regex("^(我|我们)(?:个人)?(?:感觉|觉得|认为)(这件事|这件事情|这个事|这个事情|这个问题|这件事儿)的话[，, ]+(?=$speaker|可能|还得|应该|暂时|需要)")
    private val whenReady = Regex("^(请|麻烦)(您|你)(有空|有时间|方便)的话$pause(?=帮我|把|给|看|查)")
    private val stop = Regex("(?<=就可以了|就行了|就好啦|就好了|就够了)(?=不用|不需要|不必|没必要|你可以|您可以|我会|其他)")
    private val timing = Regex("^((?:今天|明天|后天|昨天|周末|下周[一二三四五六日天])(?:下午|上午|晚上|中午|早上|早晨)|到时候)(?:的话|呢)$pause(?=$speaker)")
    private val problem = Regex("(问题|情况|原因|难点|建议|重点)(?:呢|的话)?$pause(?:就是说|就是)$pause(?=我|这|那|你|他|目前|现在|时间|成本|费用|预算|大家)")
    private val complete = Regex("(?:把|将)([^，。！？,?]{2,24}?)给(?=(?:整理好|处理好|核实|核对|检查|发给|发过来|发过去|修改好|准备好|提交|弄清楚|搞清楚|安排好|收拾好|确认好)(?:[，,。？?]|$|然后|再|之后|以后))")
    private val sequence = listOf(
        Regex("[，, ]+(?:然后呢|然后的话|再然后|然后)(?:呢)?$pause(?=接着|之后|最后|然后|同时|另外|其次|接下来|$speaker(?:再|接着|最后))") to "，",
        Regex("[，, ]+(?:然后的话|然后呢|然后就是)(?=$speaker|接下去|先|把|麻烦|请|如果|要是|等|关于|还有)") to "，然后",
        Regex("${boundary}(另外|接下来|还有|但是|不过|所以|如果|要是|因为|其实|最后|首先|其次)(?:的话|呢|啊)$pause(?=$speaker|这|那|今天|明天|现在|目前|先|再|请|麻烦|关于|把|需要|可以)") to "$1$2",
        Regex("[，, ]+(?:再一个就是|再就是|还有就是|另外就是|还有一点就是|另外一点就是)$pause(?=[一-鿿]{3})") to "，另外，",
        Regex("[，, ]+(?:所以说|所以的话)(?:呢)?$pause(?=[一-鿿]{3})") to "，所以",
        Regex("(主要原因|主要的原因|原因)(?:呢)?$pause(?:就是因为|是因为)$pause(?=[一-鿿]{3})") to "$1是"
    )

    private fun cleanStart(raw: String): String {
        if (raw.first() !in "呃嗯那这就然怎是") return raw
        var s = raw
        var n = 0
        while (n < 6) {
            val prefix = opener.find(s) ?: break
            s = s.drop(prefix.value.length)
            n++
        }
        if (n == 0 || s.length < 6 || !startsClause.containsMatchIn(s)) return raw
        return if (n > 1 || raw.first() in "呃嗯" || raw.startsWith("是这样的，") || raw.startsWith("就是我")) s else raw
    }

    fun revise(raw: String): String {
        if (raw.length !in 10..220 || !trigger.containsMatchIn(raw) ||
            guard.containsMatchIn(raw) || "的话" in raw && literal.containsMatchIn(raw)) return raw
        var text = cleanStart(raw)
        if ("有有有" in text) text = repeatedVerb.replace(text, "$1有")
        if ("就是" in text) text = nounPause.replace(text, "$1")
        if ("有" in text) text = namedObject.replace(text, "$1$2")
        if (text.startsWith("所以说")) text = cause.replaceFirst(text, "所以，")
        text = status.replaceFirst(text, "从$1的情况看，$2认为")
        text = progress.replaceFirst(text, "$1$2$3")
        text = opinionTopic.replaceFirst(text, "关于$2，$1认为")
        if (text.any { it in "我你您他她咱大" }) {
            for ((pattern, replacement) in speakerFrames) text = pattern.replace(text, replacement)
        }
        if ("问问看" in text) text = tentative.replaceFirst(text, "请问，")
        if ("一下" in text && text.endsWith("？")) text = askDirectly.replaceFirst(text, "请问，")
        if ("麻烦" in text || "请" in text || "能不能" in text || "可不可以" in text || "的话" in text) {
            for ((pattern, replacement) in courtesy) text = pattern.replace(text, replacement)
        }
        if ("就" in text) text = stop.replace(text, "，")
        if ("然后" in text && "建议" !in text && "想法" !in text) text = later.replace(next.replace(text, "，"), "，然后")
        if ("推一推" in text) text = defer.replace(text, "推迟")
        if ("的话" in text || "呢" in text) {
            text = timing.replaceFirst(text, "$1，")
            text = whenReady.replaceFirst(text, "如果$2$3，$1")
        }
        if ("就是" in text) text = problem.replace(text, "$1是")
        if (nominalSignal.containsMatchIn(text) && ("对" in text || "需要" in text || "可以" in text)) {
            text = nominal.replace(perform.replace(text, "$1$2"), "进行$1")
        }
        if ("给" in text && ('把' in text || '将' in text)) text = complete.replace(text) {
            it.value.dropLast(1)
        }
        if ('，' in text || ',' in text) {
            for ((pattern, replacement) in sequence) text = pattern.replace(text, replacement)
        }
        return text
    }
}
