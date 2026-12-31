// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Evidence for leaving an ambiguous correction alone, or marking a translation for review.
 * These checks never synthesize a name, a sign, a quoted passage or a replacement amount. */
internal object DictationIntent {
    private const val digits = "[0-9０-９零〇一二三四五六七八九十百千万亿两]"
    private val signed = Regex("(?:零下|正负|负|[-−－﹣+＋±])\\s*$digits+(?:[.点]$digits+)?")
    private val reported = Regex("(?<!除非|如果|要是|假如)(?:老师|同学|经理|主管|主任|同事|朋友|客户|医生|记者|对方|家人|他|她)(?:刚才|曾经|又)?(?:说|问)|[“”‘’「」『』\"]")
    private val rhetorical = Regex("难道|岂不是|岂能|怎么可能|何必|哪有|难不成")
    private val tentative = Regex("或许|也许|可能|大约|大概|估计|似乎|不确定|说不定|未必")
    private val question = Regex("(?:吗|么|呢)[。！! ]*$|[?？]")
    private val marker = Regex("不对|说错了|口误|哦不|更正一下|重新说一下|应该改成|我刚才讲错了")
    private val quoted = Regex("“[^”]*”|‘[^’]*’|「[^」]*」|『[^』]*』|\"[^\"]*\"")
    private val recipient = Regex("(?:通知|联系|(?:安排|转交|交|寄|发|转|送|还|退|递)给)([一-鿿]{2,5})(?=[，,。！？!?；;、\\s]|$)")
    private val familiar = Regex("[小老][一-鿿](?=，|。|、|！|？|$)|[一-鿿](?:医生|老师|主任|先生|女士|教授|经理|同学|师傅|主管)")
    private val transferred = Regex("[把将]([一-鿿]{1,12}?)(?:交给|发给|寄给|送给|还给|转给|退给|递给)")
    private val latin = Regex("[A-Za-z]+")

    // A quantity may be copied exactly while the decoder adds a cap or
    // converts a request into a report of a completed action. Warn only.
    private val restriction = Regex("仅仅|仅|只限|限于|最多|最少|至少|至多|不超过|不得超过|不低于|不多于|不少于|不足|超过|(?<!$digits)只(?=需|能|可|剩|有|收|送|发|给|寄|买|留|带|取|付|退)")
    private val completed = Regex("已经|业已|曾经|完毕|已(?=[一-鿿])|了(?=[。！？!?,， ]|$)|(?:寄出|送出|交付|发出|收到|递交|确认|安排|预订|处理|完成|结束|执行|提交|发|送|交|寄|买|领|签|收|接|给|付|存|扣|提|拿|订|转|退|借|还)了")

    fun scopeChanged(source: String, result: String): Boolean =
        mismatch(source, result, restriction) ||
            completed.containsMatchIn(source) != completed.containsMatchIn(result)

    private const val count = "$digits{1,12}(?:[.点]$digits{1,8})?[箱袋张套份杯盒包台盆瓶罐桶捆束支辆盘件本把条]"
    private const val polite = "(?:请|麻烦)?(?:你|您)?(?:先|再)?"
    private val motion = Regex("^($polite)([带提拿搬取捎推拉运送寄])([回进出过])([来去]?)($count)([。！!]?)$")
    private val missingVerb = Regex("^($polite)(?:把|将)($count)([回进出过])([来去])([。！!]?)$")

    /** A bare direction cannot serve as the action after 把. Only put back
     * the original verb when the request, count and direction agree exactly. */
    fun restoreAction(source: String, result: String): String? {
        if (source.length > 48 || result.length > 48 || ('把' !in result && '将' !in result)) return null
        val request = motion.matchEntire(source)?.groupValues ?: return null
        val returned = missingVerb.matchEntire(result) ?: return null
        val parts = returned.groupValues
        if (request[1] != parts[1] || request[5] != parts[2] || request[3] != parts[3] ||
            request[6] != parts[5]) return null
        if (request[4].ifEmpty { "来" } != parts[4]) return null
        val pos = requireNotNull(returned.groups[3]).range.first
        return result.substring(0, pos) + request[2] + result.substring(pos)
    }

    private val endpoint = Regex("(?:前往|去往|赶往|送往|送到|送至|驶往|开往|寄至|运往|抵达|到达|返回|回到|搬到|去)([一-鿿]{2,12}?)(?:吧|呢|吗)?(?=[，,。！？!?；;]|$)")
    private val meetingPoint = Regex("(?:在|到)([一-鿿]{2,12}?)(?=接[你您我他她]|等[你您我他她]|见面|集合)")
    private val actor = Regex("^(?:(?:今天|明天|后天|今晚|现在|下周|稍后|请)[，, ]*)?(咱们|我们|你们|他们|她们|我|你|您|他|她)(?!们|的)")
    private val certain = Regex("必须|务必|一定要|非得|不得不")
    private val advice = Regex("最好|可以考虑|不如|建议|应该|应当")
    private val transport = listOf(
        Regex("发车|车次|开车|班车|乘车|登车|上车|下车|候车|车辆|列车|火车|客车|汽车|公交"),
        Regex("航班|登机|起飞|降落|飞机|航机"), Regex("轮船|渡船|渡轮|开船|靠岸|启航")
    )
    private val counted = Regex("($count)([一-鿿]{0,10})(?=[，,。！？!?；;]|$)")
    private val ending = Regex("吧|呢|吗|了|左右|上下|即可|就好|就行|足够|就够了")

    private fun actorOf(text: String) = when (val who = actor.find(text)?.groupValues?.get(1)) {
        "咱们" -> "我们"
        "您" -> "你"
        else -> who
    }

    private fun lostPlace(pattern: Regex, source: String, result: String): Boolean {
        val places = pattern.findAll(source).map { it.groupValues[1] }.toList()
        if (places.isEmpty()) return false
        val translated = pattern.findAll(result).map { it.groupValues[1] }.toList()
        return if (translated.isEmpty()) places.any { it !in result } else places != translated
    }

    /** Do not guess an alternate spelling of a place or a noun after a
     * classifier. Keep the result available but prompt the speaker to check. */
    fun detailChanged(source: String, result: String): Boolean {
        val a = actorOf(source)
        val b = actorOf(result)
        if (a != null && b != null && a != b) return true
        if (certain.containsMatchIn(source) != certain.containsMatchIn(result) ||
            advice.containsMatchIn(source) != advice.containsMatchIn(result) ||
            tentative.containsMatchIn(source) != tentative.containsMatchIn(result)) return true
        if (transport.any { it.containsMatchIn(source) && !it.containsMatchIn(result) }) return true
        if (lostPlace(endpoint, source, result) || lostPlace(meetingPoint, source, result)) return true
        if (missingVerb.matches(result) && !missingVerb.matches(source)) return true
        val bare = counted.findAll(source).filter { it.groupValues[2].isEmpty() }
            .map { it.groupValues[1] }.toSet()
        if (bare.isEmpty()) return false
        return counted.findAll(result).any { n ->
            val suffix = n.groupValues[2]
            n.groupValues[1] in bare && suffix.isNotEmpty() && !ending.matches(suffix) &&
                suffix !in source && suffix.removeSuffix("来").removeSuffix("去") !in source
        }
    }

    fun preserve(text: String): Boolean {
        if (reported.containsMatchIn(text)) return true
        return marker.containsMatchIn(text) && (signed.containsMatchIn(text) || tentative.containsMatchIn(text) ||
            rhetorical.containsMatchIn(text) || question.containsMatchIn(text))
    }

    private fun mismatch(source: String, result: String, pattern: Regex, group: Int = 0): Boolean {
        fun terms(text: String) = pattern.findAll(text).map { it.groupValues[group] }.toList()
        return terms(source) != terms(result)
    }

    fun recipientChanged(source: String, result: String): Boolean =
        mismatch(source, result, recipient, 1) || mismatch(source, result, familiar)

    fun changed(source: String, result: String): Boolean {
        // Protected numeric spans split the return leg into smaller pieces. An
        // untranslated word can survive next to a number despite valid digits.
        fun words(text: String) = latin.findAll(text).map { it.value.lowercase() }.toList()
        return detailChanged(source, result) || mismatch(source, result, signed) || mismatch(source, result, quoted) ||
            mismatch(source, result, rhetorical) || mismatch(source, result, marker) ||
            recipientChanged(source, result) || mismatch(source, result, transferred, 1) ||
            words(source) != words(result)
    }
}
