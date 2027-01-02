// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Local edits are limited to the utterance. Preserve quoted text and never infer missing facts. */
internal object WrittenChinese {
    private val discourse = Regex("要不这样|我想说的是|讲一下我的想法|怎么说呢|我觉得吧|之所以|换句话说|说白了|重点是|问题在于|我现在是想|就目前|就现在|从目前|说实话|就是说|就是我|我就是|那个什么|然后|的话|考虑考虑|有一点|没有办法|我感觉|其实吧|从这个|嗯|呃")
    private val correction = Regex("不对|说错了|口误|更正一下|算了还是|哦不|呃不")
    private const val gap = "[，, ]{0,4}"
    private const val day = "(?:今天|明天|后天|大后天|下周[一二三四五六日天]|周[一二三四五六日天])"
    private const val period = "(?:上午|早上|中午|下午|晚上)"
    private const val hour = "(?:[零一二三四五六七八九十两]{1,3}|[01]?[0-9]|2[0-3])点(?:半|[零一二三四五六七八九十0-9]{1,3}分)?"
    private val clock = Regex("($day)?($period)?($hour)")
    private val restart = Regex("${gap}(?:吧${gap})?(?:不对|说错了|口误|更正一下|哦不|算了${gap}还是)${gap}(?:改到|改成|应该是|是)?${gap}")
    private val uncertain = Regex("如果|要不|或者|可能|大概|还是不是|也许|不知道|比如|我说过|不是|没|[?？]|不要|不能|不去|假设|举例|原来是")
    private val amounts = Regex("""[A-Za-z]+|[0-9０-９]+(?:[.:：][0-9０-９]+)*|[零一二三四五六七八九十百千万亿两]+(?:点|月|日|号|元|次|份|时|分|年|个|本)|[没不别勿禁止无未非]|可能|或许|大概|恐怕|应该|也许""")
    private val adverb = Regex("有一点(?=(?:太)?[高低])")
    private fun facts(s: String) = amounts.findAll(s.replace(adverb, "")).map { it.value }.toList()

    // Fold a chain of adjacent, explicit time corrections. Inherit a period only
    // on the same day. Never drop reasons or other interleaved clauses.
    private fun revisedTime(s: String): String? {
        if (uncertain.containsMatchIn(s) || !DictationSpans.validReplacement(s)) return null
        val first = clock.find(s) ?: return null
        if (first.range.first > 0 && s[first.range.first-1] in "0123456789零一二三四五六七八九十两") return null
        var (date, zone, time) = first.destructured
        var pos = first.range.last + 1
        var edits = 0
        while (pos < s.length) {
            val reset = restart.matchAt(s, pos) ?: break
            val next = clock.matchAt(s, reset.range.last + 1) ?: return null
            if (!DictationSpans.validReplacement(next.value)) return null
            val (newDay, newZone, newHour) = next.destructured
            if (newDay.isNotEmpty() && newDay != date && zone.isNotEmpty() && newZone.isEmpty()) return null
            if (newDay.isNotEmpty()) date = newDay
            if (newZone.isNotEmpty()) zone = newZone
            if (zone.isNotEmpty()) {
                val h = VoiceNumberNormalizer.field(newHour.substringBefore('点')) ?: return null
                if (h !in 1..12 || (zone == "下午" && h >= 9)) return null
            }
            time = newHour
            pos = next.range.last + 1
            edits++
        }
        if (edits == 0 || s.getOrNull(pos)?.let { it.isDigit() || it in "零一二三四五六七八九十两" } == true) return null
        val result = s.take(first.range.first) + date + zone + time + s.substring(pos)
        return result.takeUnless { correction.containsMatchIn(it) }
    }

    private val listStart = Regex("""^((?:今天|明天|下周|这周|本周|周末)?(?:要做的事(?:情)?|待办(?:事项)?|工作安排|任务))(?:有这么几个|有这么几件|有几项|如下)?[，,：: ]*(?:一个是|首先是|首先|一是)""")
    private val listSplit = Regex("""[，,；。 ]+(?:然后)?(?:还有就是|再一个是|还有一个是|还有|另外一个是|二是|三是|四是|最后是)[，, ]*(?:那个什么[，, ]*对了[，, ]*)?""")
    private fun list(s: String): String? {
        val header = listStart.find(s) ?: return null
        val items = listSplit.split(s.substring(header.range.last + 1).trimEnd('。'))
        if (items.size !in 2..8 || items.any { it.length !in 2..64 || it.any { c -> c in "。；？！" } }) return null
        return header.groupValues[1] + "：\n" + items.mapIndexed { i, item -> "${i+1}. $item" }.joinToString("\n")
    }

    // Only collapse complete, adjacent restarts. Keep the verb after a changed schedule.
    private val shifted = Regex("^((?:我们|咱们|大家)?(?:定在|准备在|安排在)?)($day$period$hour)(开会|见面|出发|集合|上课|面试|讨论)[，, ]+(?:哦|呃)?不对[，, ]*(?:改到|是)?($day$period$hour)([，,。!！].*|)$")
    private val week = Regex("^((?:请|麻烦|我们|咱们)?)(?:下周|本周|这周|上周)[，, ]+(?:呃不|不对|说错了)[，, ]*((?:下周|本周|这周|上周)[一二三四五六日天].+)$")
    private fun adjacentSchedule(s: String): String? {
        if (uncertain.containsMatchIn(s) || !DictationSpans.validReplacement(s) || '？' in s) return null
        val result = shifted.matchEntire(s)?.let {
            val (prefix, _, action, schedule, tail) = it.destructured
            if (!DictationSpans.validReplacement(schedule)) return null
            val hourText = clock.matchEntire(schedule)?.groupValues?.get(3) ?: return null
            if ((VoiceNumberNormalizer.field(hourText.substringBefore('点')) ?: return null) !in 1..12) return null
            prefix + schedule + action + tail
        } ?: week.matchEntire(s)?.let { it.groupValues[1] + it.groupValues[2] }
        return result?.takeUnless { correction.containsMatchIn(it) }
    }

    private val substitutions = listOf(
        Regex("^(?:那个[，, ]+)?要不这样(?:啊|吧)[，, ]+(?:咱们|我们)(?=先|一起|等)") to "要不我们",
        Regex("^我先(?:讲|说)一下我的想法(?:啊|吧)?[，, ]+(?:就是)?(?=我|我们|大家|这个)") to "我的想法是，",
        Regex("^我想说的是[，, ]+(?:其实)?([这那](?:次|个|项|件|份)[一-鿿]{2,8})(?:吧|呢)[，, ]+整体来看(?:的话)?[，, ]+(?=样本|数据|进度|效果|质量|结果|成本|预算|周期)") to "我认为，总体来看，$1的",
        Regex("^(我认为|我觉得)([这那](?:个|次|项|份|篇|本)[一-鿿]{2,8})呢[，, ]+主要的?问题(?:就是(?:说)?|是)[，, ]*") to "我认为，$2的主要问题在于",

        Regex("^(?:嗯+${gap}|呃+${gap}|就是说${gap}|就是${gap}){1,3}(?=我(?:觉得|认为|感觉|个人|本来|想|打算|准备))") to "",
        Regex("^我(?:就是|个人)?(?:觉得[吧呢]?|感觉[吧呢])${gap}(?=.{6})") to "我认为",
        Regex("([，, ])(?:怎么说呢|那个什么|就是说|呃+|嗯+)${gap}(?:就是)?(?=[一-鿿])") to "$1",
        Regex("就是(?:怎么说呢|那个什么)${gap}(?:就是)?") to "是",
        Regex("([一-鿿]{2,8})吧${gap}(?:我就是觉得|我觉得|我感觉)(?=可能|还得|应该|可以)") to "$1，我认为",
        Regex("([一-鿿]{2,12})它(?:现在|目前)(?=最大的问题|主要的问题|存在的问题)") to "$1目前",
        Regex("([问题点处])就是(?=它|这|我|有|使用|目前|现在|成本|时间)") to "$1是",
        Regex("它的?这个(?=使用|操作|维护)") to "",
        Regex("(使用|操作|维护|管理|学习)起来的(成本|难度|费用)") to "$1$2",
        Regex("(成本|难度|费用|价格)(?:还是|现在)?(?:有一点|有点)(?:太)?(高|低)了?") to "$1偏$2",
        Regex("${gap}然后${gap}(我觉得|我认为)?(?:后面|接下来)(?=可以|还可以|应该|需要)") to "，$1后续",
        Regex("可以稍微再(优化|改进|调整|完善)一下") to "可以进一步$1",
        Regex("还(?:得|需要)再(?:重新)?考虑考虑") to "还需要再考虑一下",
        Regex("因为([^，。！？]{2,24})的原因${gap}所以") to "因为$1，所以",
        Regex("^(?:就现在|就目前)的(?:这个)?情况(?:来看|来说|而言)[，, ]*(?=.{4})") to "从目前的情况看，",
        Regex("^从目前的(?:这些|这个)?(数据|结果)(?:上面|上)?来看[，, ]*(?=.{4})") to "从目前的$1看，",
        Regex("^(我|我们)现在是想(?:要)?(?=了解|核实|确认|弄清楚)") to "$1目前想",
        Regex("([，,])然后(我|我们)就决定") to "$1于是$2决定",
        Regex("这个事情|这件事情") to "这件事",
        Regex("其实吧${gap}(?=我|这个|这件)") to "其实，",
        Regex("([，,])然后(?:我觉得|我认为)(?=可以|还要|最好|应该)") to "$1我认为",
        Regex("然后(?:呢|就是)?${gap}(?=但是|所以|因此|不过|而且)") to "",
        Regex("([，。！？])，+") to "$1"
    )

    // Move only whole, explicitly linked clauses. Keep the words inside each slot intact.
    private const val clause = "[^，。？！；,!?;\\n]{2,44}"
    private const val speaker = "(?:我|我们|大家|咱们|你|你们|您|他|她|他们|她们)"
    private val clauses = listOf(
        // Keep the scope of conditions, attribution, uncertainty and negation
        // inside their original clauses. Do not invent a subject or a causal link.
        Regex("^($speaker)(?:这边)?(现在|目前)?(最)?(关心|在意)的(?:问题|事情)?(?:呢|吧)?${gap}(?:就是|是)${gap}($clause)([。]?)$") to
            "$1$2$3$4$5$6",
        Regex("^($clause)[，, ]+(?:这件事|这个事|这事)(?:儿)?(?:吧|呢)?[，, ]*(我|我们)(?:个人)?(?:觉得|认为|感觉)(?:吧|呢)?[，, ]*($clause)([。]?)$") to
            "关于$1，$2认为$3$4",
        Regex("^(?:要是|如果)($clause)的话${gap}($speaker)(就|才|也|还是|可能|也许|应该|可以|需要|最好)($clause)([。]?)$") to
            "如果$1，$2$3$4$5",
        Regex("^($speaker)(?:这边)?(?:想要|想)(?:跟|向)($speaker)(强调|说明)(?:一下)?的(?:事情)?(?:呢|吧)?${gap}(?:就是|是)${gap}($clause)([。]?)$") to
            "$1想向$2$3，$4$5",
        Regex("^($speaker)(?:的)?(建议|想法|意见)(?:呢|吧)?${gap}(?:就是|是)${gap}先($clause)${gap}(?:然后|之后)(?:呢)?${gap}再($clause)([。]?)$") to
            "$1的$2是先$3，再$4$5",
        Regex("^($clause)[，, ]+(?:主要的?原因(?:呢|吧)?(?:就是|是)|主要是因为)[，, ]*(?:因为)?($clause)([。]?)$") to
            "$1，主要原因是$2$3",
        Regex("^($clause)[，, ]+(?:这个)?原因(?:呢|的话)?(?:就是|是)[，, ]*(?:因为)?($clause)([。！]?)$") to "因为$2，所以$1$3",
        Regex("^(我|我们)(现在)?想(?:要)?弄清楚的(?:问题)?(?:就是|是)[，, ]*($clause)([。？]?)$") to "$1$2想弄清楚$3$4",
        Regex("^($clause)[，, ]+(?:前提是|条件是)(?:说)?[，, ]*($clause)([。]?)$") to "在$2的前提下，$1$3",
        Regex("^([这那](?:个|份|次|项|篇|本)[一-鿿]{2,6})(?:吧|呢|的话)[，, ]*我(?:就是|个人)?(?:觉得|感觉)(?:吧)?[，, ]*(可能|恐怕|应该|也许)?(?:还得|还需要)(?:再)?(?:想想|考虑考虑|考虑一下)([。]?)$") to "我觉得$1$2还需要再考虑一下$3",
        Regex("^([^，。？！；,!?; ]{1,16})之所以($clause)[，, ]*是因为($clause)([。]?)$") to "因为$3，所以$1$2$4",
        Regex("^(我|我们)(?:这边)?想说的(?:就是|是)[，, ]*(如果|要是)($clause)(?:的话)[，, ]+(我|我们|你|您|大家)(?:就)?($clause)([。]?)$") to "如果$3，$4就$5$6",
        Regex("^(我|我们)(现在|目前)?担心的(?:一个问题)?(?:呢|的话)?(?:就是|是)[，, ]*($clause)([。]?)$") to "$1$2担心$3$4"
    )
    private val unsafeMove = Regex("但是|不过|虽然|要么|除非|否则|或者|是不是|能不能|要不要|据说|听说|再说|能否|[吗呢]$")

    private val relation = Regex("因为|原因|前提是|条件是|弄清楚|担心|想说的|觉得|感觉|关心的|在意的|说明|强调|的话|建议|想法|意见")
    private fun restructure(text: String): String? {
        if (text.length !in 10..112 || unsafeMove.containsMatchIn(text)) return null
        if (!relation.containsMatchIn(text)) return null
        for ((pattern, replacement) in clauses) {
            if (!pattern.matches(text)) continue
            val candidate = pattern.replaceFirst(text, replacement)
            if (facts(candidate).sorted() == facts(text.replace("担心的一个问题","担心的问题")).sorted()) return candidate
        }
        return null
    }

    // Use local discourse boundaries, so separators and clauses can vary
    // independently. Only move a condition when the speaker explicitly
    // relates it to a single preceding clause.
    private val conversational = Regex("怎么说呢|的意思是|我是说|的话呢|要我说|在哪|你看能不能|你看能否|你看可不可以|[啊嘛哈吧呢][，,]|是.{1,5}[，,]不过")
    private val literal = Regex("不是|也许|可能|不一定|大概|举例|比如|听说|据说|复述|说过|说了|对话|原句|逐句|口头|不对|说错|口误|修改|改成|更正|[？！?!；;：:\\n]")
    private val proposal = Regex("^你看(能不能|可不可以|能否)(?:这样|这么着)[，, ]+((?:把|先|让|请)$clause[？?])$")
    private val detached = Regex("^($clause?)[，, ]*(?:我的意思(?:就是|是)|我是说)[，, ]*(?:如果|要是)?($clause)的话(?:呢)?([。]?)$")
    private val scoped = Regex("要是|如果|除非|只要|即使|假如|虽然|但是|或者|是否|的话|因为|所以|否则|不然|说的是")
    private val spokenLinks = listOf(
        // The speech act (question, hedge or recommendation) stays intact.
        Regex("^(最[一-鿿]{2,10})的(?:地方|一点|问题)在(?:哪里|哪儿|哪)呢[，, ]+(?:就)?是[，, ]*(?=[一-鿿])") to "$1的是，",
        Regex("^($clause)的话[，, ]+要我说[，, ]+(?=能|最好|应该|需要|咱们|咱|先)") to "$1，",
        Regex("^((?:我|我们)(?:想|需要)(?:先)?(?:了解|确认|核实|弄清楚))的(?:问题|事情)?(?:呢|嘛)[，, ]*(?:就是|是)[，, ]*") to "$1",
        Regex("^(?:怎么说呢|我的意思就是说)[，, ]+(?=[一-鿿]{3})") to "",
        Regex("^(?:如果|要是)($clause)的话呢[，, ]+(?=我|你|他|她|大家|咱们|请|先)") to "如果$1，",
        Regex("^([一-鿿]{2,16}(?:的那|的这)[一二两三四五六七八九十]?[件个本份张台套])吧(?=[，, ])") to "$1",
        Regex("(^|[，, ])([一-鿿]{2,16})(?:嘛|啊|哈)(?=[，, ])") to "$1$2",
        Regex("(^|[，, ])(可是|不过|然后|但是|所以|还有|接下来|另外)呢(?=[，, ]|得|我|你|还|先|就)") to "$1$2",
        Regex("(^|[，, ])([一-鿿]{2,5})是\\2(了?)(?=[，, ]+(?:不过|但是|可是|然而))") to "$1$2$3",
        Regex("([，, ])(?:那个什么|怎么说呢|要我说|就是说)[，, ]+(?=[一-鿿])") to "$1",
        Regex("(自己|大家|我们|咱们)这边(?=已经|还没|准备|需要|打算)") to "$1"
    )

    // Normalize the framing of the whole utterance. Slots are copied
    // verbatim, including the subject, negation and degree of certainty.
    private val framing = listOf(
        Regex("^(?:就我(?:自己|个人)而言[吧呢]?[，, ]*我是?觉得|我(?:个人)?[吧呢]?(?:其实)?是觉得)(?:呢|吧)?[，, ]*(?=[一-鿿]{3})") to "我认为，",
        Regex("^([这那](?:次|份|个|件|场|项|本|家|笔|段|条)[一-鿿]{2,10})的话[，, ]+(我|我们|大家|他们|你们)(?:这边)?(?=目前|现在|暂时|已经|尚未|还没|仍然|需要)") to "关于$1，$2",
        Regex("^(?:说白了[吧呢]?[，, ]+)?([一-鿿]{2,12})之所以([一-鿿]{2,15}?)[啊呢呀嘛]?[，, ]+就是因为([一-鿿]{3,30})([。]?)$") to "$1$2，原因是$3$4",
        Regex("^(?:那个[，, ]*)?(我们?(?:有点|有些|比较|很)?担心)[啊呢嘛]?[，, ]+(到时候)?要是([一-鿿]{3,25})的话[，, ]+([一-鿿]{2,8})就(得|需要|只能|会)([一-鿿]{2,20})([。]?)$") to "$1，如果$2$3，$4就$5$6$7"
    )
    private val frameSignal = Regex("之所以|而言|的话|我个人|我是觉得|其实是觉得")
    private val frameGuard = Regex("别改|不要改|逐字|复述|原文|怎么说呢|转述|据说|听说|说过|原话|例如|比方|举例|是不是|不一定|不是|引用|[“”「」？?；;：:]")
    // Framing only. Keep both arguments in their original order, even when
    // a person, a number, a negative or a hedge occurs inside one of them.
    private val stance = Regex("^(?:嗯+|呃+)?${gap}我(?:个人)?的(看法|意见|意思)[呢吧]?${gap}就是(?:说)?[呢吧]?${gap}(.{4,90})$")
    private val sequence = Regex("^先($clause?)${gap}然后呢?${gap}再($clause)(。?)$")
    private val concession = Regex("^虽然($clause?)${gap}但是呢?${gap}($clause)(。?)$")
    private val explanation = Regex("^($speaker)之所以($clause?)[呢啊]?${gap}主要是因为($clause)(。?)$")
    private val nested = Regex("据说|听说|举例|例如|表示|问我|说过|转述|原样|说的是|如果|除非|假如|(?<!主)要是|是否|能不能|是不是|[吗么][。 ]?$|[？?!！；;：:\n]")

    // Rewrite only complete clause frames. Copy each argument in order and
    // keep the speaker, tense, modality and condition on the same side.
    private val linked = listOf(
        Regex("^就(目前|现在)(?:的)?(?:这个)?情况(?:来[说看]|而言)?[，, ]+(我|我们)(?:个人)?(倾向于|建议|希望|认为|觉得)($clause)[，, ]+($clause)(。?)$") to
            "从$1的情况看，$2$3$4，$5$6",
        Regex("^(?:怎么说呢|这么说吧|我想说的是)[，, ]+就是([这那](?:件|个|项|次|份|笔|场)[一-鿿]{2,8}?)(我|我们)(考虑过了|想了一下|研究过了|讨论过了)[，, ]+($clause)(。?)$") to
            "关于$1，$2$3，$4$5",
        Regex("^(我|我们)的意思(?:就是|是)(?:说)?[，, ]+(?:如果|要是)($clause?)的话[，, ]+($speaker)(就|才|也|可能|应该)($clause)(。?)$") to
            "$1的意思是，如果$2，$3$4$5$6",
        Regex("^(?:怎么说呢|这么说吧|我想说的是)[，, ]+($clause)[，, ]+(还是应该|所以|不过|但是)($clause)(。?)$") to
            "$1，$2$3$4",
        Regex("^(?:怎么说呢|这么说吧|我想说的是)[，, ]+($clause)[，, ]+主要原因(?:就)?是因为($clause)(。?)$") to
            "$1，主要原因是$2$3",
        Regex("^就我(?:自己|个人)而言[啊呢吧]?[，, ]+我(?:个人)?(认为|倾向于|建议|觉得)($clause)[，, ]+(不过|但是|而且|所以|只是)($clause)(。?)$") to
            "我$1$2，$3$4$5",
        Regex("^($speaker)之所以($clause?)[啊呢]?[，, ]+主要的?原因(?:呢|啊)?${gap}(?:就是|是)(?:因为|由于)($clause)(。?)$") to
            "$1$2，主要原因是$3$4",
        Regex("^(我|我们)(?:的建议|想提的建议)(?:呢|吧)?${gap}(?:就是|是)(?:说)?${gap}(如果|要是)($clause?)的话[，, ]+(我们|咱们|你们|大家)?先($clause?)${gap}然后呢?${gap}再($clause)(。?)$") to
            "$1建议，如果$3，$4先$5，再$6$7",
        Regex("^(我|我们)(现在|目前)?想(?:要)?确认的(?:问题|事情)?(?:呢|吧)?${gap}(?:就是说[，, ]+|(?:就是|是)${gap})($clause?)到底(能不能|有没有|可不可以|会不会|是不是)($clause)([。？?]?)$") to
            "$1$2想确认$3到底$4$5$6",
        Regex("^(我|我们)(现在|目前)?担心的(?:问题|事情)?(?:呢|吧)?${gap}(?:就是|是)(?:说)?${gap}(?:如果|要是)($clause?)的话[，, ]+($clause)(。?)$") to
            "$1$2担心，如果$3，$4$5",
        Regex("^([这那](?:件|个|项|次|份|笔|场)[一-鿿]{2,10})(?:呢|的话)[，, ]+(我|我们)(这边)?(目前|现在|暂时)(还没|还没有|没|没有)(?:办法|法(?=办理|进行|确定|交付|完成|支付|签|交|发|给|去|把))($clause?)[，, ]+(?:主要|主要的?原因)(?:就是|是)因为($clause)(。?)$") to
            "关于$1，$2$3$4$5办法$6，主要原因是$7$8"
    )
    private val reported = Regex("转述|引用|听说|据说|复述|举例|比如|例如|原句|对话|说过|的话题|[：:；;！!\\n]")

    private fun link(raw: String): String? {
        if (raw.length !in 14..148 || reported.containsMatchIn(raw)) return null
        for ((pattern, replacement) in linked) {
            val next = pattern.replaceFirst(raw, replacement)
            if (next == raw) continue
            return next.takeIf { facts(it) == facts(raw) }
        }
        return null
    }

    fun position(raw: String): String? {
        if ("的话" in raw || "原因" in raw || "确认" in raw || "主要是因为" in raw ||
            "而言" in raw || raw.startsWith("就目前") || raw.startsWith("就现在") ||
            raw.startsWith("怎么说呢") || raw.startsWith("这么说吧") || raw.startsWith("我想说的是")) link(raw)?.let { return it }
        if (raw.length !in 12..112 || ("之所以" !in raw && "就是" !in raw)) return null
        if (nested.containsMatchIn(raw)) return raw.takeIf { stance.matches(raw) }
        val result = explanation.matchEntire(raw)?.let {
            val (who, action, reason, end) = it.destructured
            "$who$action，主要原因是$reason$end"
        } ?: stance.matchEntire(raw)?.let {
            val (kind, rest) = it.destructured
            val intro = if (kind == "看法") "我认为，" else "我的${kind}是"
            val body = when {
                sequence.matches(rest) -> sequence.replaceFirst(rest, "先$1，再$2$3")
                concession.matches(rest) -> concession.replaceFirst(rest, "虽然$1，但$2$3")
                rest.first() in '一'..'鿿' && rest.none { c -> c in "，," } -> rest
                else -> return null
            }
            intro + body
        } ?: return null
        return result.takeIf { facts(raw) == facts(it) }
    }

    private val need = Regex("([，, ])(咱们|我们|大家)得先(?:搞清楚|弄明白|弄清楚)")
    private val responsible = Regex("到底是由谁(?:来)?(负责|承担|管理|跟进)的([。]?)$")
    private val convincing = Regex("还是挺有([一-鿿]{1,4}力)的([。]?)$")
    private fun frame(raw: String): String? {
        if (raw.length !in 13..105 || !frameSignal.containsMatchIn(raw) || frameGuard.containsMatchIn(raw)) return null
        for ((pattern, replacement) in framing) {
            val next = pattern.replaceFirst(raw, replacement)
            if (next != raw) {
                val result = next.replace(need,"$1$2需要先明确")
                    .replace(responsible,"由谁$1$2").replace(convincing,"比较有$1$2")
                return result.takeIf { facts(it) == facts(raw) }
            }
        }
        return null
    }

    fun compose(raw: String): String {
        frame(raw)?.let { return it }
        if (raw.length !in 10..220 || !conversational.containsMatchIn(raw)) return raw
        proposal.matchEntire(raw)?.let { return it.groupValues[1] + it.groupValues[2] }
        if (literal.containsMatchIn(raw)) return raw
        detached.matchEntire(raw)?.let {
            val (result, condition, stop) = it.destructured
            if (!scoped.containsMatchIn(result + condition) &&
                (result.endsWith("吧") || result.endsWith("也行") || result.endsWith("也可以")))
                return "如果$condition，$result$stop"
        }
        if ("还是" in raw) return raw
        var draft = raw
        for ((rule,value) in spokenLinks) draft = rule.replace(draft,value)
        return if (draft.length >= 6 && facts(raw) == facts(draft)) draft else raw
    }

    fun revise(raw: String, first: String, punctuation: Boolean): String {
        if (punctuation && !correction.containsMatchIn(raw)) RegisterEditor.ordered(raw)?.let { return it }
        if ('\n' in first || DictationSpans.hasListHeader(raw)) return first
        if (correction.containsMatchIn(raw)) {
            if (first != raw && !correction.containsMatchIn(first)) return first
            return revisedTime(raw) ?: adjacentSchedule(raw) ?: first
        }
        if (punctuation) {
            if ("首先" in raw || "一个是" in raw || "一是" in raw) list(raw)?.let { return it }
            restructure(raw)?.let { return it }
        }
        val register = if (punctuation && raw.length >= 9) RegisterEditor.revise(first) else first
        if (raw.length < 12 || !discourse.containsMatchIn(raw)) return register
        if (register != first && register.startsWith("我认为，")) return register
        var draft = register
        for ((pattern, replacement) in substitutions) draft = pattern.replace(draft, replacement)
        if (!punctuation && '，' !in raw) draft = draft.replace('，', ' ')
        if (draft == first || draft.isBlank() || facts(draft) != facts(first)) return first
        return draft.trim()
    }
}
