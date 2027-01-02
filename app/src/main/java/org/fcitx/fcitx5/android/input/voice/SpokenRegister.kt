// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Edit grammatical frames only. Do not replace the subject matter inside them. */
internal object SpokenRegister {
    private const val gap = "[，, ]{0,3}"
    private const val boundary = "(^|[，, ])"
    private val excluded = Regex(
        "原封|原句|保留|别动|字样|口吃|人名|地名|叫作|举例|原话|台词|歌词|语气|发音|个字|重复|强调|转述|复述|说过|问过|据说|比如|意思是说|[：:；;！!\\n]")
    private val lead = Regex("^(?:[呃嗯]{1,4}$gap|(?:那个什么|那个|这个|就是说|怎么说呢|然后呢)[，, ]{1,3})")
    private val start = Regex("^(?:我(?:们|这边|个人|现在|打算|觉得|想|准备|需要|希望|认为|记得|最近|刚才|以前)|请问|麻烦|其实|如果|要是|因为|所以|关于|目前|现在|今天|昨天|明天|刚才|最近|当时|首先|咱们|大家)")
    private val assent = Regex("^(?:我们?)?(?:已经)?(?:明白|知道|清楚|了解|同意|收到|理解|答应|没问题|确认收到)")
    private val question = Regex(
        "^(?:(?:就是)?我(?:这边|这里)?(?:呢)?${gap}(?:就是)?想(?:要)?(?:请教|请问|咨询|问)(?:问一下|一下子|一下|下|一问|问看(?=[，, ])|问)?|我(?:现在)?还有(?:一个|个)问题${gap}(?:就是|是)${gap}|请问一下|想请问(?:一下)?|想问一下)$gap")
    private val interrogative = Regex(
        "什么|怎么|如何|哪里|哪儿|哪[些个种一条天家位辆班]|几[点时号天次年张个]|多久|多长|多少|多远|谁|何时|为何|能否|是否|有没有|能不能|可不可以|需不需要|要不要|会不会|[吗么][。？?]?$")
    private val indirect = Regex("^(?:一下|下|一个|您|你|大家|同事|医生|老师|经理|客服|别人|对方|他|她)|问过|再问|告诉|他说|她说|他说过|提到|不知|还是说|[，,].{0,4}(?:其实|结果|可是|但|不过|然后|再决定|再考虑|再说)")
    // A reported intention to ask a third party is not a question addressed
    // to the recipient. Preserve it before any general question formatter.
    private val reportedQuestion = Regex("^(?:我(?:这边)?想(?:问|请教|咨询)(?:问|一下|下)?)(?:[一-鿿]{0,3}(?:医生|老师|同事|家人|经理|路人|师傅|领导|导师|同学|教授|主任|朋友|客服|店员|父母)|他们?|她们?|别人|对方)|^我想问.*(?:没机会|没有机会|没来得及|没问|没能问|忘了问|[，,](?:但|不过|可是|结果))")
    private val mention = Regex("说我(?:个人|这边)|(?:个字|几个字|两句话)(?:怎么|念|听|读|写|是)")
    fun preserve(raw: String): Boolean =
        ("问" in raw || "咨询" in raw || "请教" in raw) && reportedQuestion.containsMatchIn(raw) ||
            ("说我" in raw || "个字" in raw || "两句话" in raw) && mention.containsMatchIn(raw)

    private val requests = listOf(
        "能不能" to "能否", "可不可以" to "是否可以", "需不需要" to "是否需要",
        "有没有办法" to "是否有办法", "要不要" to "是否要", "怎么样才能" to "如何才能",
        "要怎么才能" to "如何才能", "怎么才能" to "如何才能", "啥时候" to "什么时候")
    private val personal = Regex("${boundary}(我们|我)(?:这边|个人)(?:的话)?(?:呢|吧)?$gap(?=打算|计划|准备|希望|想要|想请|想先|想问|想把|想跟|想和|想确认|觉得|认为|建议|需要先|会尽快|已经把|已经将)")
    private val opinion = Regex("${boundary}(我们|我)(?:个人)?(?:是这么想的|是这样想的|的意思(?:呢)?就是(?:说)?|想说的(?:呢)?就是(?:说)?)[，, ]+(?=我们|我|咱们|大家|如果|要是|先|最好|可以|应该|这|那)")
    private val request = Regex("${boundary}(?:就是想|我想|我就是想)(麻烦|请)(您|你)(?:这边)?(?:帮我|帮忙)(?=把|查|看|问|确认|核实|发|给|找|处理|安排|转|联系|检查|跟进|修改)")
    private val link = Regex("[，, ]+(?:然后呢|然后)$gap(?=再把|再由|再将|再给|再去|再让|再做|再到|再跟|再说|我们再|我再|你再|您再)")
    private val proposal = Regex("^(我们|我)(现在|目前)?的(?:一个)?(?:想法|建议)(?:呢)?(?:是这样(?:子)?的|是这么回事)[，, ]+(?:就是(?:说)?)?$gap(我们|咱们|大家|你们)(可不可以|能不能|是不是可以)([^，。！？?]{2,60}(?:，[^，。！？?]{2,60}){0,2})[？?。]?$")
    private val conditional = Regex("^((?:如果|要是)[^，,。！？?]{3,36})的话[，, ]+那(我们|我)(?:这边)?(?=就先|就暂时|就不|就再|就只|就没|就可能|就得)")
    private val about = Regex("^((?:我们|咱们)?(?:这个|那个|这次|那次|这份|那份|这个月|这学期)[一-鿿]{1,10}(?<!说|听|讲|传|写|留|教))的话呢[，, ]+(?:就是说[，, ]+)?(?=我|他|她|以前|现在|目前|原来|今年|去年|上个月|下个月|春天|夏天|秋天|冬天)")
    private val askYou = Regex("^(?:我(?:这边|这里)?(?:呢)?${gap}(?:就是)?想问问)(你|您)${gap}(?=这个|那个|今天|明天|现在|怎么|去|从)")
    private val aside = Regex("^其实呢[，, ]+(?=我|咱们|大家)")
    private val contrast = Regex("[，, ]+(?:但是呢|可是呢|不过呢)(?![，, ])(?=[一-鿿]{3})")
    private val causal = Regex("[，, ]+(?:所以说呢|所以说|所以呢)$gap(?=[一-鿿]{3})")
    private val redundant = Regex("(我们|我|你|他们|他|她)(觉得|认为|希望|特别|非常|比较|真的|已经|现在|刚才|应该|就|还|会|要去|想要|是一个|在这里|那时候)\\1\\2(?=[一-鿿]{2})")
    private val ordinal = Regex("第第(?=[一二三四五六七八九十0-9]+[个月天次届期回章节])")
    private val broken = Regex("([我你他她])\\1{1,5}(?=在|会|也|就|还|可以|可能|不是|不想|不能|没有|曾经|小时候|小时|特别|比较|其实|喜欢|觉得|认为|记得|知道|想问|希望|需要|发现|好像|好奇|不太|很|要去|打算|说的|这边|昨天|最近|以前|一直|每次|第一次|上次|平时|经常)")
    private val innerPause = Regex("(特别|非常|比较|很|一直)就是(?=讨厌|喜欢|害怕|担心|想要|想把|想去|在等|觉得|感觉|希望|考虑|重新|先把|先去|再去|尽快|提前|比较|受到|安排|需要)")
    private val topic = Regex("^(?:然后)?(?:就是)?(?:还有|有)(?:一件|一个|件|个)(?:事儿|事情|事)(?:呢|啊)?[，, ]+(?:就是说|就是|是)$gap(?=我|我们|他|她|今天|明天|昨天|刚才|如果|关于|大家|请)")
    private val turn = Regex("^(?:其实|但是|如果|因为|所以|虽然|然后|当时|后来|以前|现在|还有|那|那时候|那么|有时候|不过|而且|比如)?[，, ]*(?:我我|你你|他他|她她)")

    private fun cleanLead(input: String): String {
        if (input[0] !in "呃嗯那这就怎然") return input
        var rest = input
        var count = 0
        while (count < 6) {
            val prefix = lead.find(rest) ?: break
            rest = rest.substring(prefix.value.length)
            count++
        }
        if (count == 0 || rest.length < 6 || !start.containsMatchIn(rest) || assent.containsMatchIn(rest)) return input
        if (count == 1 && input[0] !in "呃嗯") return input
        return rest
    }

    private fun directQuestion(s: String): String {
        val prefix = question.find(s) ?: return s
        val content = s.substring(prefix.value.length).trimEnd('。', '?', '？')
        if (content.length !in 4..80 || indirect.containsMatchIn(content) || !interrogative.containsMatchIn(content)) return s
        var body = content.removeSuffix("啊").removeSuffix("呀")
        if ('，' !in body && ',' !in body) {
            for ((from, to) in requests) {
                if (from in body) {
                    body = body.replaceFirst(from, to)
                    break
                }
            }
        }
        return "请问，$body？"
    }

    fun normalize(input: String): String {
        if (input.length !in 7..190 || excluded.containsMatchIn(input)) return input
        var s = cleanLead(input)
        if (turn.containsMatchIn(s)) s = broken.replaceFirst(s, "$1")
        if ("第第" in s) s = ordinal.replace(s, "第")
        if ("就是" in s) s = innerPause.replace(s, "$1")
        if (s.any { it in "我你他她" }) s = redundant.replace(s, "$1$2")
        if ("这边" in s || "个人" in s) s = personal.replace(s, "$1$2")
        if ("的话" in s) {
            s = conditional.replaceFirst(s, "$1，$2")
            s = about.replaceFirst(s, "$1，")
        }
        if ("然后" in s) s = link.replace(s, "，")
        if (s.startsWith("其实呢")) s = aside.replaceFirst(s, "其实")
        if ("想法" in s || "建议" in s) proposal.matchEntire(s)?.let {
            val (speaker, time, group, modal, action) = it.destructured
            val ask = if (modal == "能不能") "能否" else "是否可以"
            return "$speaker${time}有个建议：$group$ask$action？"
        }
        if ("事" in s && "就是" in s) s = topic.replace(s) {
            if ("还有" in it.value || "然后" in it.value) "另外，" else ""
        }
        if ("问问" in s && interrogative.containsMatchIn(s)) s = askYou.replaceFirst(s, "请问$1，")
        if ("问" in s || "咨询" in s || "请教" in s) {
            val q = directQuestion(s)
            if (q != s) return q
        }
        if (s.length < 12 || '？' in s || '?' in s) return s
        if ("我" in s) s = opinion.replace(s, "$1$2认为，")
        if ("帮" in s) s = request.replace(s, "$1$2$3帮我")
        if ('呢' in s) s = contrast.replace(s, "，不过")
        if ("所以" in s) s = causal.replace(s, "，所以")
        return s
    }
}
