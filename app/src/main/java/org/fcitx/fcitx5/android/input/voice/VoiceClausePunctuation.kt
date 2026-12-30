// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Insert marks only, never substitute recognized words or complete a missing argument. */
internal object VoiceClausePunctuation {
    private const val kin = "[我你他她](?:妈妈?|爸爸?|哥哥?|姐姐?|弟弟?|妹妹?|爷爷|奶奶|外婆|外公)"
    private const val actor = "(?:[我你他她]们?|您|大家|咱们)"
    private const val speaker = "(?:$actor|老师|医生|师傅|同事|朋友|经理|司机|店员|护士|客服)"
    private const val number = "[零〇一二三四五六七八九十两0-9]{1,3}"
    private val literal = Regex("[“”‘’「」『』《》\"<>@/]|原文|照着念|逐字|照抄|照读|不要改|这个句子|怎么写|口头禅|www\\.")
    private val quotation = Regex(
        "^((?:$speaker)?的?原话是)([一-鿿]{3,60})([你您](?:可)?(?:别|不要)把(?:那个|这个)?)([一-鿿])(字(?:漏|删|写错|说错|看错)[了掉啊呀]*)$"
    )
    private val emphasis = Regex("^(别急|别慌|慢点|快点|等等|小心|停下|别动|别走)\\1(?=$actor[一-鿿]{3})")
    private val inquiry = Regex("^(?:有没有人知道|谁能告诉我|有谁知道|请问有没有人知道)(?=[一-鿿]{4,40}(?:怎么|哪里|多远|多久|几点|哪儿|多少钱|多少|哪条))")
    private val questionBoundary = Regex("吗(?=$actor(?:这|刚|已经|还|现在|准备|需要|想|有|没|要|不)[一-鿿A-Za-z]{2})")
    private val topic = Regex("^([这那][一-鿿]{2,14}[啊呀呢])(是[一-鿿]{2,12}的)(?=就[一-鿿]{2,14}吧$)")
    private val subjectChange = Regex(
        "(?:(?:正在?|在)(?:施工|修路|堵车|排队|开会|上课|下雨)|没有?(?:网络|信号|声音|时间|空位))" +
            "(?=[你您]们?(?:在|去|换|先|别|最后|刚才|等|帮|能|再))"
    )
    private val relatives = Regex("(?<!说的)是$kin(?=$kin(?:要|得|去|会|正在|已经|还|刚|负责)(?!一起|一同|共同|都))")
    private val assignment = Regex(
        "(?:去|到|在)[一-鿿]{1,7}(?:找|接|送|陪|等)[我你他她您]们?" +
            "(?=[一-鿿]{2,5}(?:这边|那边)(?:由|让)?[一-鿿]{1,4}(?:去|来|负责|处理)(?:就好|就行)?$)"
    )
    private val schedule = Regex(
        "$number(?:点(?:半|一刻|三刻|${number}分)?|号|日|分)(?=(?:时间|地点|地址|人员|安排|内容|流程|位置)(?:不变|照旧|还是原来|维持原))"
    )
    private const val condition = "(?:如果|(?<![主重需])要是)"
    private const val denial = "也(?:不代表|不意味着|不等于|不能说明)"
    private val negativeCondition = Regex("(?:即使|哪怕|就算|$condition)[一-鿿]{3,18}?(?=$denial)")
    private val nextAction = Regex("$denial[一-鿿]{3,16}?(?=[你您]们?先[一-鿿]{2})")
    private val objectVerb = Regex("(?:让|请|叫|等|陪|跟|催|帮|替|要|告诉|希望|建议|同意|通知|支持|喜欢|答应|允许|相信|要求|提醒|认为|觉得|担心)$")
    private val consequence = Regex(
        "$condition[一-鿿]{3,16}?(?=就(?:请|先|再|别|不要|记得|赶紧|直接|立即|尽快|开|去|打电话))"
    )
    // Keep the subject with its main clause. Avoid guessing after a verb such as
    // “同意” where “我们” could instead be its object.
    private val conditionalSubject = Regex(
        "^$condition[一-鿿]{0,12}?(?:下雨|下雪|刮风|有雾|堵车|晚点|来不及|有空|方便|没问题|时间允许|天气好|天气不好)" +
            "(?=${actor}就[一-鿿]{2})"
    )
    private val timeFrame = Regex("(?:的时候|之后|之前)(?=$speaker(?:说|告诉|提醒|建议|问))")
    private val contrast = Regex("(?:还行|不错|没问题|挺好|还好|不太好)(?=就是[一-鿿]{3})")
    private val clarification = Regex("^(我们?)没(?:有)?说[一-鿿]{2,16}?(?<![让叫请听要跟对给和找向])(?=\\1说(?:的是)?[一-鿿]{2,24}$)")
    private val hold = Regex("^[一-鿿]{1,12}(?:还没(?:有)?|尚未)(?:签字?|审核|审批|通过|确认|核对|批准|付款|到齐|准备好)(?=(?:先|暂时)(?:别|不要)[一-鿿]{1,16}$)")
    private val assistance = Regex("[他她]们?帮[我你他她]们?[一-鿿]{1,6}?(?:好了|完了)(?=说(?:这|那|今天|明天|下次|以后|如果|要是|还|可以))")
    private val conclusion = Regex("(?<!之)所以(?=(?:我们|大家|咱们|你们)[一-鿿]{4})")
    private val confirmation = Regex(
        "(?:先|别|不要|麻烦)[一-鿿]{1,10}(?:一遍|一趟|一会儿?|一次|一下|回来|过去|再说|太[久远近晚早快慢多少])(?=行吗$)"
    )

    fun preserve(text: String): Boolean = literal.containsMatchIn(text)

    fun insert(text: String): String {
        if (text.length !in 6..256 || text.any { it in "。，；：、！？,.;:!?\n" }) return text
        // Only delimit reported speech when an explicit follow-up names a unique quoted character.
        if ("原话" in text) {
            val (intro, quote, request, word, tail) = quotation.matchEntire(text)?.destructured ?: return text
            if (quote.count { it == word.single() } != 1) return text
            return "$intro“$quote”，$request“$word”$tail"
        }
        var value = emphasis.replace(text, "$1，$1，")
        value = inquiry.replace(value, "$0，")
        if ('吗' in text) value = questionBoundary.replace(value, "吗？")
        value = topic.replace(value, "$1，$2，")
        if ('是' in text) value = relatives.replace(value, "$0，")
        if ('你' in text || '您' in text) value = subjectChange.replace(value, "$0，")
        if ('边' in text) value = assignment.replace(value, "$0，")
        if (text.any { it in "点号日分" }) value = schedule.replace(value, "$0，")
        if ("也不" in text) {
            value = negativeCondition.replace(value, "$0，")
            value = nextAction.replace(value) {
                // The next pronoun can still be the object of e.g. 希望 or 要求.
                if (objectVerb.containsMatchIn(it.value)) it.value else it.value + "，"
            }
        }
        if ("就" in text) value = conditionalSubject.replace(value, "$0，")
        if ("我说" in text || "我们说" in text) value = clarification.replace(value, "$0，")
        if (("还没" in text || "尚未" in text) && '说' !in text && '问' !in text)
            value = hold.replace(value, "$0，")
        if ("就" in text) value = consequence.replace(value) {
            // 同意我就… is ambiguous. Never move the pronoun into the condition.
            if (it.value.last() in "我你您他她它们家人谁" || objectVerb.containsMatchIn(it.value)) it.value
            else it.value + "，"
        }
        if (text.length < 20) return value

        value = timeFrame.replace(value, "$0，")
        value = contrast.replace(value, "$0，")
        // In a long report a fresh subject with a completed action can start a new sentence.
        if ('帮' in value) value = assistance.replace(value) { match ->
            val at = match.range.first
            val split = at >= 12 && value[at - 1] !in "，。？请让叫找托由给靠要是跟和的为"
            (if (split) "。" else "") + match.value + "，"
        }
        if (value.length >= 32 && '。' in value) value = conclusion.replace(value, "。所以")
        if (value.endsWith("行吗")) value = confirmation.replace(value, "$0，")
        return value
    }
}
