// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.translation.HyRewrite

/** Additional constraints for spoken drafts. The literal mode never starts an inference. */
internal object DictationRewrite {
    // Remove isolated hesitation sounds only between pause marks. Keep affirmative
    // 嗯, onomatopoeia and names inside ordinary words intact.
    private val hesitationPause = Regex("""([，,、])\s*(?:[嗯呃]{1,3}\s*[，,、]\s*)+(?=[一-鿿])""")
    private val repeatedStart = Regex("""(^|[。！？；，])(我想|我觉得|我们先|麻烦你|咱们|请你)[，,、 ]+\2(?=[一-鿿])""")
    private val wordyRequest = Regex("""(请你|麻烦你|能不能|我们|咱们)(先|再|一起|尽快)?进行(?:一个|一下)(讨论|确认|核对|检查|沟通)(?=[，。！？吧]|$)""")
    private val typoShould = Regex("""(我|你|他|她|我们|大家|这件事)因该(?=会|能|要|先|去|在|是|可以|已经|怎么)""")
    private val typoAgain = Regex("""(请你|麻烦你|能不能|可以|我想)在(?=(?:发|说|看|读|检查|确认|核对)一(?:次|遍)(?!之后|以后|前|后))""")
    private val hesitation = Regex("""那个那个|就是说|然后然后|[嗯呃]{2,}|([一-鿿])\1{2,}""")
    private val qualifiers = Regex(
        """可能|也许|大概|或许|估计|应该|差不多|不一定|不确定|如果|除非|只要|至少|最多|之前|之后|昨天|今天|明天|后天|上午|下午|晚上|凌晨|""" +
            """\b(?:maybe|perhaps|might|probably|unless|if|before|after|tomorrow|today|yesterday)\b|""" +
            """[零〇一二两三四五六七八九十百千万亿幺]{2,}|[哈呵嘻嘿]{2,}|真的真的""",
        RegexOption.IGNORE_CASE
    )

    private val quoted = Regex("""[“”‘’「」『』"]|原话|逐字|照抄|别改|不要改|https?://|www\.|@""")
    private val preamble = Regex("""(^|[。！？；])(?:[嗯呃]+[，、 ]+|然后就是说[， ]*|就是那个[， ]*|那个那个[， ]*(?=我|你|咱们|麻烦|请)|那个[， ]*(?=我想|你帮|咱们|麻烦|请)|就是说[， ]*)+""")
    private val stumble = Regex("""([我你他她])\1{2,}(?=[刚想要在觉有说今明])""")
    private val emptyTopic = Regex("""(今天|明天|这件事|这个问题|这个快递|这个项目|我这边|我们这边)的话(?=[，、 ]|就|可能|我|你|想|要|有|麻烦)""")
    private val correction = Regex("""不对[，。 ]?是|不对[，。 ]|说错了|我是说|更正一下|改口|不是.{1,24}[，,]?是""")
    private val movingModal = Regex("""(今天|明天|昨天|后天)(?:的话)?(可能|也许|大概)(?:就是说)?(上午|下午|晚上|凌晨)""")
    // Preserve both the magnitude and its unit, including spoken decimals and temperatures.
    private const val magnitude = """[零〇一二两三四五六七八九十百千万亿幺\d]++(?:[点.][零〇一二两三四五六七八九幺\d]++)?+"""
    private const val unit = """(?:平方公里|平方米|平方厘米|立方米|公里|千米|厘米|毫米|米|毫升|升|毫克|千克|克|公斤|斤|摄氏度|华氏度|度|℃|℉|元|美元|[%％])"""
    private val measurements = Regex("""(?:零下|零上|负|正负|百分之|[+−-])$magnitude$unit?|$magnitude$unit""")
    private val timeAndCount = Regex("""[零〇一二两三四五六七八九十百千万亿\d]+(?:点半|个半小时|小时半|片|粒|包|盒|袋|箱|杯|张|份|个|位|年|天|小时|分钟|秒|点|人|件|次|块|元|套|瓶|斤|公斤|号|月|日)|周[一二三四五六日天]|星期[一二三四五六日天]""")
    private val numeric = Regex("""[¥￥€£$]?[+-]?\d+(?:[.,:/]\d+)*(?:[%％])?""")
    private val negation = Regex("""不要|不得|不能|禁止|不|没|别|未|勿|无|莫|拒绝""")
    private val spokenCode = Regex("""(?:密码|验证码|编号|尾号|号码|房号|座号)(?:是|为)?[零〇一二两三四五六七八九十百千万亿幺\d]+""")
    // Compare the model with the prepared draft. A stutter can change the text
    // following a negative in the raw transcript, e.g. 别发发错了.
    private val negativeContext = Regex("""(?:${negation.pattern})[一-鿿]{0,3}""")
    private val latin = Regex("""[A-Za-z]+(?:[._-][A-Za-z0-9]+)*""")
    private val confirmAgain = Regex("""(我想|麻烦你|请你|能不能|可以)在(?=确认一下|核对一下|检查一下)""")
    private val fillerLink = Regex("""(想问一下|想说|我觉得|可能|我们先)就是说[， ]*""")
    private val redundantCause = Regex("""的原因是因为(?=.{2,})""")
    // A changed action can reverse the user's intent even if all numbers are intact.
    // Preserve who does what for whom. Compare against the cleaned draft so
    // removing a repeated opening does not itself look like a change of speaker.
    private val participants = Regex("""[我你他她它咱您]们?|本人|对方|大家""")
    private val direction = Regex("""(?:给|向|交由|转交|寄往|从|由|替|为|帮)(?:[我你他她它咱您]们?|本人|对方|大家)""")
    // Restrict edits around routes, recipient names, address components and questions.
    private val namedRole = Regex(
        """(?:给|由|向|替|帮|转交|通知|联系|告诉)(?![我你他她它咱您])[一-鿿]{1,3}|请[小老阿][一-鿿]|""" +
            """[一-鿿]{1,3}(?:先生|女士|老师|经理|主任|医生|师傅|同学)|""" +
            """(?:^|[，。！？])[一-鿿]{2,3}(?=通知|联系|告诉|转交)"""
    )
    private val address = Regex("""[一-鿿]{1,2}(?:街道|大道|小区|机场|车站|高铁站|站|公寓|广场|大厦|路|巷|村|镇|区|市|省)|[\d一二三四五六七八九十]+(?:楼|层|室|栋|单元|幢|弄)""")
    private val question = Regex("""是不是|能不能|难道|怎么会|岂不是|谁说|何必|怎么可能|是否|[吗呢嘛][?？。！!]?|[?？]""")
    private val actions = Regex("""取消|[买卖借付收退转寄取删签抢订锁]|开会|关机|开机|请假|出席|答应|同意|拒绝""")
    private val subjectless = Regex("""(^|[。！？])通过([^，。！？]{2,24}?)，?使(我们|我|他|她|大家)(?=学会|掌握|了解|明白|懂得|认识到)""")
    private val redundantConclusion = Regex("""(能不能|能否|是否)([^，。！？]{1,14})的关键在于([^，。！？]{2,24})的结果(?=[。！？]|$)""")
    private val danglingTime = Regex("""^([^。？！？，,]{4,32})，(今天晚上|明天上午|明天下午|今天下午)([。！？]?)$""")
    private val brokenDiscourse = Regex("""^(?:其实)?我这边(?:的话)?就是想跟你说一下(?:[，,]|(?=如果|明天|今天|咱们|我们))""")
    private val already = Regex("""以经(?=到|在|去|有|没|完成|结束|发|收到|开始|准备|知道|看|吃|做|过了|是|把|给|跟|和|跟进)""")
    private val locationEcho = Regex("""((?:去|到|往|从|过|经由)[一-鿿]{0,4}?)([一-鿿])\2([一-鿿])\3(?=站|机场|大桥|高铁站)""")
    private val repeatedVerb = Regex("""(?<=明天|今天|别)发发(?=别|错了)""")
    private val headStutter = Regex("""^我{2,}(?=刚才|今天|明天|想问)""")
    // Collapse only at unambiguous word boundaries. Never deduplicate numbers or all AA/ABAB.
    private val repetition = Regex(
        """在在(?=于|地铁|路上)|(?<=资)料料(?=[。！？]|$)|(?<=结)果果(?=[。！？]|$)|""" +
        """(?<=已[经經])到到(?=了|楼下|家了)|快快(?=递)|麻麻(?=烦)|(?<=使)用用(?=这个|那个)|""" +
        """(?<=不)太太(?=好|清楚|明白)|(?<=明|今|昨|改)天天(?=发|再去)|(?<=车|东)站站(?=坐)|""" +
        """(?<=这)件件(?=事)|实实(?=在没)|做做(?=到哪)|(?<=微信)上上(?=$|[。！？])|番番(?=茄)"""
    )
    private val shiftedMeaning = Regex("""(?:挺|真|太|很)麻烦|(?:等|去|来|看|吃|买|付款|还款|转账)了""")
    private val garbledAmount = Regex("""([一二三四五六七八九][百千万亿])\1(?=元|块|万|亿)""")
    private val special = Regex("""[一-鿿]""")

    /** Deterministic draft for ASR disfluencies. Never edit quoted phrases or self-corrections. */
    fun clean(text: String): String {
        if (!special.containsMatchIn(text) || quoted.containsMatchIn(text) || garbledAmount.containsMatchIn(text)) return text
        if (correction.containsMatchIn(text)) {
            val fixed = text.replace(repetition) { it.value.first().toString() }.replace(repeatedVerb, "发")
            return if (safe(text, fixed)) fixed else text
        }
        val draft = text.replace(hesitationPause, "$1")
            .replace(preamble, "$1")
            .replace(repeatedStart, "$1$2")
            .replace(wordyRequest, "$1$2$3一下")
            .replace(typoShould, "$1应该")
            .replace(typoAgain, "$1再")
            .replace("我个人觉得", "我觉得")
            .replace("提前预先", "提前")
            .replace("目前为止为止", "目前为止")
            .replace(brokenDiscourse, "")
            .replace(headStutter, "我")
            .replace(repetition) { it.value.first().toString() }
            .replace(locationEcho, "$1$2$3")
            .replace(subjectless, "$1通过$2，$3")
            .replace(redundantConclusion, "$1$2，关键在于$3")
            .replace(danglingTime) { match ->
                if (qualifiers.containsMatchIn(match.groupValues[1])) match.value
                else match.groupValues[2] + match.groupValues[1] + match.groupValues[3]
            }
            .replace(stumble, "$1")
            .replace(emptyTopic, "$1")
            .replace(fillerLink, "$1")
            .replace("然后然后", "然后")
            .replace("我想问问一下", "我想问一下")
            .replace("快下来下来", "快下来")
            .replace("我想问一下就是说", "我想问一下")
            .replace("在在等", "在等")
            .replace("有没有时间可以帮", "有没有时间帮")
            .replace("所以说这个", "所以这个")
            .replace("一起共同", "一起")
            .replace("共同一起", "一起")
            .replace("我们大家", "我们")
            .replace(redundantCause, "，因为")
            .replace(already, "已经")
            .replace("时侯", "时候")
            .replace(confirmAgain, "$1再")
            .replace("，，", "，")
            .trimStart('，', ' ')
        return draft.takeIf { it.any(Char::isLetter) && safe(text, it) } ?: text
    }

    // Conservative, local alternatives remain available while the model loads or if it
    // returns an unchanged draft. Always review, never silently overwrite the dictation.
    fun styled(original: String, style: Int): String {
        if (!shouldRun(original, style)) return original
        val base = clean(original)
        if (correction.containsMatchIn(original)) return base
        val rules = when (style) {
            1 -> listOf("我认为" to "我觉得", "请您" to "麻烦你", "我们可以" to "咱们可以",
                "因此" to "所以", "目前" to "现在", "是否可以" to "能不能", "此外" to "另外")
            2 -> listOf("我觉得" to "我认为", "请你" to "请您", "麻烦你" to "烦请您",
                "能不能" to "是否可以", "所以" to "因此", "另外" to "此外", "谢谢你" to "感谢您")
            3 -> listOf("我想跟你说一下" to "我想说", "我个人认为" to "我认为", "进行讨论" to "讨论",
                "进行确认" to "确认", "在这个时候" to "此时", "因为这个原因" to "因此")
            4 -> listOf("我觉得" to "我认为", "可以看出" to "可见", "这个问题" to "该问题",
                "这个方法" to "该方法", "所以" to "因此", "有关系" to "有关", "比如" to "例如")
            5 -> listOf("我觉得" to "我认为", "请你" to "烦请您", "麻烦你" to "烦请您",
                "看一下" to "查看", "确认一下" to "确认", "回复一下" to "回复", "谢谢你" to "感谢您")
            6 -> listOf("这个时候" to "此刻", "渐渐地" to "渐渐", "慢慢地" to "缓缓",
                "夜色降临" to "夜幕降临", "天黑了" to "天色暗了", "风吹过" to "风拂过")
            else -> emptyList()
        }
        val draft = rules.fold(base) { text, (from, to) -> text.replace(from, to) }
        return if (draft != base && safe(original, draft)) draft else base
    }

    fun shouldRun(text: String, style: Int): Boolean {
        if (style !in 0..6 || text.none(Char::isLetter)) return false
        if (quoted.containsMatchIn(text) || garbledAmount.containsMatchIn(text)) return false
        if (correction.containsMatchIn(text)) return clean(text) != text
        return style != 0 || text.length > 12 || hesitation.containsMatchIn(text) || clean(text) != text
    }

    fun needsModel(original: String, draft: String, style: Int): Boolean =
        !correction.containsMatchIn(original) && (style != 0 || draft == original || draft.length > 20 || hesitation.containsMatchIn(draft))

    fun choose(original: String, prepared: String, proposed: String?): String {
        if (proposed.isNullOrBlank() || proposed == original) return prepared
        HyRewrite.sameDelivery(prepared, proposed)?.let { return if (it) proposed else prepared }
        if (!safe(original, proposed)) return prepared
        fun Regex.roles(text: String) = findAll(text).map { it.value.replace('您', '你') }.toList()
        if (participants.roles(prepared) != participants.roles(proposed) ||
            direction.roles(prepared) != direction.roles(proposed)) return prepared
        fun negativeTargets(text: String) = negativeContext.roles(
            text.filterNot(Char::isWhitespace).replace("没有办法", "没法")
        )
        if (negativeTargets(prepared) != negativeTargets(proposed)) return prepared
        if (shiftedMeaning.findAll(proposed).any { it.value !in prepared }) return prepared
        if (namedRole.roles(prepared) != namedRole.roles(proposed) ||
            address.roles(prepared) != address.roles(proposed) ||
            question.roles(prepared.replace('?', '？')) != question.roles(proposed.replace('?', '？'))) return prepared
        if (actions.findAll(prepared).map { it.value }.toList() != actions.findAll(proposed).map { it.value }.toList()) return prepared
        if (proposed.startsWith("以下是") || proposed.startsWith("改写后") || proposed.startsWith("整理后")) return prepared
        if (proposed.length > prepared.length + maxOf(6, prepared.length / 3)) return prepared
        return proposed
    }

    fun safe(original: String, candidate: String): Boolean {
        if ("给" in original) HyRewrite.sameDelivery(original.replace(preamble, "$1"), candidate.replace(preamble, "$1"))?.let { return it }
        fun Regex.tokens(text: String) = findAll(text).map { it.value.lowercase() }.toList()
        // “今天可能下午” and “今天下午可能” carry the same time and uncertainty.
        fun markers(s: String) = qualifiers.tokens(s.replace(typoShould, "$1应该").replace(movingModal, "$1$3$2"))
        fun counts(s: String) = timeAndCount.tokens(s.replace(wordyRequest, "$1$2$3一下").filterNot(Char::isWhitespace))
        return markers(original) == markers(candidate) &&
            negation.tokens(original) == negation.tokens(candidate) &&
            measurements.tokens(original.filterNot(Char::isWhitespace)) ==
            measurements.tokens(candidate.filterNot(Char::isWhitespace)) &&
            spokenCode.tokens(original) == spokenCode.tokens(candidate) &&
            numeric.tokens(original) == numeric.tokens(candidate) &&
            counts(original) == counts(candidate) &&
            latin.tokens(original) == latin.tokens(candidate)
    }
}
