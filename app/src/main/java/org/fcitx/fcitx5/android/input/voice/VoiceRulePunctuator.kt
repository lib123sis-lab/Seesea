/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * Text-layer punctuation for offline dictation.
 *
 * The acoustic model emits unpunctuated text. This object only applies deterministic,
 * reversible rules; it never rewrites a word, invents content or changes the decoder.
 * Spoken punctuation is accepted only at a clause boundary so ordinary words such as
 * "句号键" survive. A trailing full stop is added only when the draft has no terminal
 * punctuation yet, which also makes repeated calls idempotent.
 */
internal object VoiceRulePunctuator {
    private val spoken = linkedMapOf(
        "省略号" to "……",
        "感叹号" to "！",
        "逗号" to "，",
        "句号" to "。",
        "问号" to "？",
        "顿号" to "、",
        "分号" to "；",
        "冒号" to "：",
        "换行" to "\n",
        "回车" to "\n",
    )

    /** Longest first so "感叹号" is not consumed as "号". */
    private val discourse = listOf(
        "换句话说", "总的来说", "更重要的是", "与此同时", "除此之外",
        "但是", "不过", "然后", "所以", "因为", "而且", "另外", "其实", "总之", "比如", "如果", "虽然",
    )

    private val terminal = "。！？!?…；;，,、：:\n"
    private val questionEndings = listOf(
        "吗", "呢", "对吧", "是吧", "好吧", "了吧", "么", "嘛", "没有", "是不是", "对不对", "好不好", "行不行",
        "可不可以", "能不能", "会不会", "要不要", "有没有", "为什么", "怎么样", "怎么办",
    )
    private val questionStarts = listOf(
        "为什么", "怎么", "怎样", "如何", "是否", "多少", "谁", "哪里", "哪儿", "几点", "多大",
    )

    fun finish(language: String, text: String, hotwords: List<String> = emptyList()): String {
        if (text.isBlank()) return ""
        val normalized = VoiceHotwordNormalizer.normalize(text, hotwords)
        return if (language == "en") english(normalized) else chinese(normalized)
    }

    private val affirmativeQuestion = Regex("(?:能不能|可不可以|要不要|有没有|是不是|行不行|会不会|需不需要|方便不方便|好不好)")
    private val quoted = Regex("“[^”]*”|‘[^’]*’|「[^」]*」|『[^』]*』")
    private val indirect = Regex("^(?:我|我们|他|她)?(?:也|还)?(?:想知道|知道|不知道|不清楚|不确定|没说|不管|无论|告诉|说明|记得|问过|说过)")
    private val inquiry = Regex("^(?:请问|麻烦问一下|我想请问|能否|可否)|(?:几点|多久|多少钱|哪儿|哪里|怎么办|怎么样|多少人|几号|几岁|谁)(?:了|呀|啊)?$")

    private fun isQuestion(value: String): Boolean {
        // Questions inside a quotation do not determine the surrounding sentence type.
        val outside = if (value.any { it in "“‘「『" }) quoted.replace(value, "…") else value
        val tail = outside.substring(outside.indexOfLast { it in "。！？!?；;\n" } + 1).trim()
        if (tail.endsWith("吗") || tail.endsWith("呢")) return true
        if (tail.startsWith("请问") || tail.startsWith("能否")) return true
        if (indirect.containsMatchIn(tail) || VoiceFlowPunctuation.reportedQuestion(tail)) return false
        if (tail.endsWith("没有") && (tail == "没有" || tail.endsWith("都没有") ||
                tail.endsWith("也没有") || tail.endsWith("并没有") || tail.endsWith("还没有"))) return false
        if (tail.startsWith("什么都") || tail.startsWith("谁都") || tail.startsWith("怎么也")) return false
        return questionEndings.any { tail.endsWith(it) } || questionStarts.any { tail.startsWith(it) } ||
            inquiry.containsMatchIn(tail) || affirmativeQuestion.containsMatchIn(tail)
    }

    private fun chinese(text: String): String {
        val explicit = applySpoken(text)
        var value = explicit.trimEnd { it != '\n' && it.isWhitespace() }
        if (explicit == text && !VoiceClausePunctuation.preserve(value)) {
            if ("怎么" in value || "还是" in value || "问" in value)
                VoiceDirectQuestion.punctuate(value)?.let { return it }
            if ("怎么" in value) VoiceFeeQuestion.punctuate(value)?.let { return it }
            if ("第一" in value) value = DictationSpans.punctuateList(value)
            val unmarked = '，' !in value
            value = VoiceClausePunctuation.insert(value)
            if (unmarked) value = VoiceFlowPunctuation.insert(value)
            if ("原话" !in value) value = insertDiscourseCommas(value)
        }
        if (value.isEmpty()) return ""
        val last = value.last()
        if (last in terminal || last == '”' || last == '’' || last == '）' || last == '】' ||
            last == '》' || last == '」' || last == '』') return value
        val question = isQuestion(value)
        return value + if (question) "？" else "。"
    }

    private fun english(text: String): String {
        val value = text.trimEnd()
        if (value.isEmpty()) return ""
        val last = value.last()
        if (last in ".!?;:，" || last == '…') return value
        val lower = value.lowercase()
        val question = value.endsWith("?") || questionEndings.any { lower.endsWith(it) } ||
            listOf("who ", "what ", "where ", "when ", "why ", "how ", "do ", "does ", "did ",
                "can ", "could ", "would ", "should ", "is ", "are ", "am ", "will ")
                .any { lower.startsWith(it) }
        return value + if (question) "?" else "."
    }

    /**
     * Converts explicit spoken punctuation. A token is accepted when it follows a content
     * character and either ends the draft or is followed by another content character.
     * Tokens followed by 键/号/符/字 or preceded by another punctuation name are ordinary words.
     */
    internal fun hasSpokenCommands(text: String): Boolean = applySpoken(text) != text

    private fun applySpoken(text: String): String {
        var value = text
        for ((word, mark) in spoken) value = replaceSpoken(value, word, mark)
        return value
    }

    private fun replaceSpoken(text: String, word: String, mark: String): String {
        if (word !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (i + word.length <= text.length && text.startsWith(word, i) && acceptsSpoken(text, i, word)) {
                while (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1)
                if (mark == "\n") {
                    while (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1)
                    if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                } else if (out.lastOrNull() != mark.last()) {
                    out.append(mark)
                }
                i += word.length
                while (i < text.length && text[i] == ' ') i++
            } else {
                out.append(text[i])
                i++
            }
        }
        return out.toString()
    }

    private fun acceptsSpoken(text: String, at: Int, word: String): Boolean {
        val before = text.getOrNull(at - 1) ?: return false
        val after = text.getOrNull(at + word.length)
        if (before in "句问感叹逗顿分冒省略") return false
        if (text.startsWith("怎么", at + word.length) || text.startsWith("的用法", at + word.length) ||
            text.startsWith("是什么", at + word.length) || text.startsWith("按钮", at + word.length)) return false
        if (after != null && after in "键号符字") return false
        if (before.isWhitespace() || before.isLetterOrDigit() || before in '\u4e00'..'\u9fff' || before in "，。！？；：、,.!?;:") return after == null ||
            after.isWhitespace() || after.isLetterOrDigit() || after in '\u4e00'..'\u9fff' ||
            after in "，。！？；：、,.!?;:"
        return false
    }

    private fun insertDiscourseCommas(text: String): String {
        if (text.length < 8) return text
        val out = StringBuilder(text)
        var i = 1
        while (i < out.length) {
            val marker = discourse.firstOrNull { out.startsWith(it, i) }
            if (marker == null) {
                i++
                continue
            }
            // “需要另外准备” uses 另外 as an adverb, not a new clause.
            val joined = (marker == "所以" && out[i - 1] == '之') ||
                (marker == "另外" && out[i - 1] in "要需用得能可请再")
            if (!joined && shouldComma(out, i, marker.length)) {
                out.insert(i, '，')
                i += marker.length + 1
            } else {
                i += marker.length
            }
        }
        return out.toString()
    }

    private fun shouldComma(text: CharSequence, at: Int, length: Int): Boolean {
        val before = text[at - 1]
        if (before in terminal || before == '，' || before == '、' || before == '；' || before == '：') return false
        if (before !in '\u4e00'..'\u9fff') return false
        if (at + length >= text.length) return false
        // At least four content characters since the previous punctuation, so short
        // phrases such as "然后呢" are not chopped apart.
        var count = 0
        var i = at - 1
        while (i >= 0 && text[i] !in terminal && text[i] != '，' && text[i] != '、' && text[i] != '；' && text[i] != '：') {
            count++
            i--
        }
        return count >= 4
    }
}

/** Additional high-confidence boundaries in unpunctuated Mandarin. Never rewrite the lexical spans. */
private object VoiceFlowPunctuation {
    // A short name by itself is weak evidence. Require direct address, an attribution,
    // or two subjects with the same predicate. Exclude common time and discourse words.
    private const val surname = "[赵钱孙李周吴郑王冯陈褚卫蒋沈韩杨朱秦尤许何吕施张孔曹严华金魏陶姜谢邹喻柏水窦章云苏潘葛范彭郎鲁韦昌马苗凤花方俞任袁柳唐罗薛雷贺倪汤殷毕安常乐傅齐康伍余顾孟黄萧尹姚邵汪毛戴宋庞熊纪舒屈项董梁杜阮蓝闵席季贾江郭林钟徐邱高夏蔡田胡程丁邓曾谭刘肖兰于叶段卢麦欧陆樊石鲍龚乔穆郝赖盛易白龙廖史邢洪温文侯黎简关万崔武]"
    private const val name = "(?:[小老]$surname|$surname(?:老师|医生|经理|师傅|同学|主任|先生|女士)|" +
        "(?!周[一二三四五六日天末]|方便|方向|安排|安静|尤其|许多|曾经|高兴|文件|文章|方式|简单|简直|谢谢|项目|金额)$surname[一-鿿])"
    private const val subject = "(?:$name|[我你他她]们?|您|大家|老师|同事|医生)"
    private val report = Regex("^$subject(?:刚才|之前|还|曾经)?(?:追问|问过|问)(?:了)?[我他她你您]们?[^，,。！？!?]{2,48}$")
    fun reportedQuestion(text: String) = '问' in text && report.matches(text)
    private val vocative = Regex(
        "^$name(?=(?:[你您]们?(?:到|去|在|有|能|想|要|还|会|准备|已经)|[A-Z]{2,8})[一-鿿A-Za-z0-9]{1,32}[吗呢]$" +
            "|(?:请[把将帮给在先勿]|别忘了|不要忘记|麻烦你)[一-鿿A-Za-z0-9]{2})"
    )
    private val invitation = Regex("(?:去|到|来|参加)[一-鿿]{2,16}(?=[你您]们?(?:有空|方便|能来|有时间|要来)吗$)")
    private val nextQuestion = Regex("吗(?=[一-鿿A-Za-z0-9]{2,32}[吗呢]$)")
    private val attribution = Regex("^([一-鿿A-Za-z0-9]{3,36}吗)($subject(?:问道|问|追问|反问))$")
    private val pause = Regex("([了啦]) {2,}(?=[一-鿿]{1,10}呢$)")
    private val parallel = Regex("^($subject(负责|处理|准备|安排|管理|跟进)[一-鿿A-Za-z0-9]{2,18}?)(?=$subject\\2[一-鿿A-Za-z0-9]{2,18}$)")
    private val steps = Regex("^(?:[我你他她]们?|咱们|大家|请)?先([去到用做把看拿读写查])[一-鿿A-Za-z0-9]{2,24}?(?=再\\1[一-鿿A-Za-z0-9]{2})")
    private val finalStep = Regex("再[一-鿿A-Za-z0-9]{3,24}?(?=最后(?:回|去|到|用|把|再|做|检查|确认|提交|保存))")
    // Restrict perfective 过 to verbs: “过了今天还要…” is a time expression.
    private val complete = Regex(
        "(?:(?:看|听|读|查|问|确认|检查|核对|讨论|联系|沟通)过了|(?:做|读|看|听|查|核对|准备|处理|检查|安排)[完好]了|结束了)" +
            "(?=[一-鿿]{2,10}?(?:还得|还需要|还要|尚未|仍需)|[我你他她]们(?:会|准备|打算|要))"
    )
    private val topic = Regex("^(?:关于|至于|针对)[一-鿿A-Za-z0-9]{3,32}?(?=[我你他她]们?(?:已经|刚刚?|准备|打算|建议|想要))")
    private val nextTopic = Regex("[一-鿿](?=还有(?:一?件事|一?个问题|一点)要(?:说明|提醒|注意|补充|确认|强调))")
    private val instruction = Regex(
        "(?:^|[，。])(?:就|请|大家|你们)?先(?:去|到|在|用|把|完成|处理)[一-鿿]{2,16}?" +
            "(?=(?:不用|不要|不必|别再)(?:在|去|到|把|做|等|重复|担心|重新)[一-鿿]{2})"
    )
    private val handoff = Regex("(?:过去|过来|回来)了?(?=[一-鿿]{2,5}[那这]边(?:只|会|负责|需要))")
    private val elapsed = Regex(
        "(了[一-鿿]{2,8}?)((?:[一二三四五六七八九十两几]{1,3}|[0-9]{1,3})(?:天|分钟|小时|周|个月|年)(?:之|以)?后)" +
            "(?=$subject[一-鿿]{1,6}了[一-鿿]{1,12}$)"
    )
    // Split only between successive numbered items with explicit measurements.
    private const val measured = "(?:重|长|宽|高|单价为|价格为|售价为|需要)[0-9]{1,6}(?:[.][0-9]{1,6})?(?:公斤|千克|克|斤|米|厘米|元|小时|分钟)"
    private val numberedMeasures = Regex("第[一二三四五六七八九](件|箱|个|台|段|组)$measured(?=第[二三四五六七八九十]\\1$measured)")
    private val measurement = Regex("[0-9](?:千克|公斤|克|吨|米|公里|厘米|斤|升|件|元|箱|台)(?=(?:单价|总价|价格|运费|重量|长度|金额|数量|费用)(?:是|为|约)[0-9])")
    private val remainder = Regex("[0-9](?=(?:其他|其余|剩下的)[一-鿿]{0,6}(?:不变|保持|照旧|不动|不改|另计))")

    fun insert(text: String): String {
        if (text.length !in 5..256 || text.any { it in "。；：、！？,;:!?\n" } || "原话" in text) return text
        var value = text
        if (text.length >= 24) {
            value = topic.replaceFirst(value, "$0，")
            if ("还有" in text) value = nextTopic.replace(value, "$0。")
            if ('边' in text) value = handoff.replace(value, "$0，")
        }
        if ('先' in text && ('不' in text || '别' in text)) value = instruction.replace(value, "$0，")
        if ('吗' in value) {
            if (text.endsWith('问') || text.endsWith("问道")) {
                attribution.matchEntire(text)?.destructured?.let { (question, speaker) ->
                    return "“$question？”$speaker"
                }
            }
            if (text.endsWith('吗') || text.endsWith('呢')) {
                value = nextQuestion.replace(value, "吗？")
                value = invitation.replace(value, "$0，")
            }
        }
        if ("  " in text) value = pause.replace(value, "$1。")
        if ('先' in text && '再' in text && steps.containsMatchIn(value)) {
            value = steps.replaceFirst(value, "$0，")
            if ("最后" in text) value = finalStep.replaceFirst(value, "$0，")
        }
        if ('了' in text) {
            if ('后' in text) value = elapsed.replace(value, "$1。$2，")
            value = complete.replace(value, "$0。")
        }
        if (text.any { it in '0'..'9' }) {
            if ('第' in value) value = numberedMeasures.replace(value, "$0，")
            value = measurement.replace(value, "$0，")
            value = remainder.replace(value, "$0，")
        }
        value = parallel.replaceFirst(value, "$0，")
        return vocative.replaceFirst(value, "$0，")
    }
}

/** Require a direct address or a complete route / choice. “还是” alone can mean “still”. */
internal object VoiceDirectQuestion {
    private const val polite = "(?:请问(?!候|好)|麻烦问一下|我想问一下|想请问一下)"
    private val greeting = Regex("^([你您]好)([，, ]*)($polite[，, ]*[一-鿿0-9A-Za-z-]{3,48})$")
    private val route = Regex("^(?:从[一-鿿A-Za-z0-9]{1,12})?[去到往][一-鿿A-Za-z0-9]{1,16}(?:怎么走|怎么去|怎么坐车|怎么换乘)[啊呀呢]?$")
    private const val option = "[一-鿿A-Za-z0-9:-]{1,12}"
    private const val address = "[你您]们?(?:说|指|问|选|提到)的是"
    private val alternatives = Regex(
        "^((?:$address|[你您]们?(?:要|选|想要))?(?:哪(?:一?[天个种边站款]|里|儿)|几点|什么时候|几号))" +
            "([，, ]*)(${option}还是$option)$"
    )
    private val directChoice = Regex("^(?:$address|[你您]们?(?:要|选|想要|喜欢|想喝|想吃|想去)(?!的|是))${option}还是$option$")
    private const val day = "(?:今天|明天|后天|(?:下|这|本)?(?:周|星期|礼拜)[一二三四五六天日末])"
    private val timeChoice = Regex("^(?:${day}还是$day|(?:上午|中午|下午|晚上)还是(?:上午|中午|下午|晚上))$")
    private val report = Regex("原话|原样|逐字|保留|照抄|不知道|不清楚|不确定|还没|没说|说过|转述|听说|问我|问他|问她")
    private val statement = Regex("还是(?:要|得|先|别|不|没|算了|很|老样子|一样)|都行|都可以|都没|再说|[吧了]$")
    private val reportedRoute = Regex("问|知道|清楚|告诉|明白|解释|说|打听")

    fun punctuate(text: String): String? {
        if (text.length !in 5..64 || text.last() in "。！？!?" || report.containsMatchIn(text)) return null
        greeting.matchEntire(text)?.destructured?.let { (greet, pause, body) ->
            return greet + pause.ifEmpty { "，" } + body + "？"
        }
        if ("怎么" in text && route.matches(text) && !reportedRoute.containsMatchIn(text)) return "$text？"
        if ("还是" !in text || text.indexOf("还是") != text.lastIndexOf("还是") ||
            statement.containsMatchIn(text)) return null
        alternatives.matchEntire(text)?.destructured?.let { (ask, pause, choices) ->
            return ask + pause.ifEmpty { "，" } + choices + "？"
        }
        return if (timeChoice.matches(text) || directChoice.matches(text)) "$text？" else null
    }
}

/** Shared service vocabulary. Never turn a statement about someone else's price into a request. */
internal object VoiceFeeQuestion {
    private const val service = "(?:这边|这里|这儿)?(?:停车(?:过夜)?|过夜停车|行李寄存|寄存行李|租车|洗车|机场接送|接送机|接机|送机|上门维修|上门安装|快递寄件|寄快递)"
    private val original = Regex("^((?:嗯|呃)?(?:我想问一下|麻烦问一下|请问))?([，, ]*)($service(?:怎么算钱|怎么收费|怎么计费)[啊呀呢]?)$")
    private val polite = Regex("^(请问[，, ]*$service)怎么算钱[啊呀呢]?([？?。]?)$")

    fun punctuate(text: String): String? {
        val (intro, pause, body) = original.matchEntire(text)?.destructured ?: return null
        return if (pause.isEmpty() && intro.endsWith("问一下")) "$intro，$body？" else "$text？"
    }

    fun polish(text: String, punctuation: Boolean): String {
        val (subject, end) = polite.matchEntire(text)?.destructured ?: return text
        return subject + "怎么收费" + if (punctuation && end.isEmpty()) "？" else end
    }
}

/**
 * A deliberately narrow text-layer hotword normalizer.
 *
 * It only restores the canonical spelling/casing of Latin hotwords, including a recognizer's
 * spaced form ("Deep Seek" -> "DeepSeek"). Chinese hotwords are left byte-for-byte intact:
 * [VoiceTermCorrection] handles terms separately. Acoustic hotword boosting is not claimed here.
 */
internal object VoiceHotwordNormalizer {
    private const val MAX_HOTWORDS = 128
    private const val MAX_HOTWORD_CHARS = 48

    fun normalize(text: String, hotwords: List<String>): String {
        if (text.isEmpty() || hotwords.isEmpty()) return text
        val compact = text.filterNot(Char::isWhitespace).lowercase()
        var value = text
        val seen = HashSet<String>()
        for (raw in hotwords) {
            val word = raw.trim()
            if (word.length !in 2..MAX_HOTWORD_CHARS || !seen.add(word.lowercase())) continue
            if (seen.size > MAX_HOTWORDS) break
            if (word.none { it in 'a'..'z' || it in 'A'..'Z' }) continue
            val body = word.filter { !it.isWhitespace() }
            // Short names must be explicit acronyms, not ordinary short words.
            if (body.length < 4 && (body.length < 2 || !body.all { it in 'A'..'Z' })) continue
            // Most personalized terms are absent. Skip allocating and compiling a pattern
            // for every non-match on the final-result callback.
            if (body.lowercase() !in compact) continue
            val pattern = buildString {
                append("(?<![A-Za-z0-9])")
                body.forEachIndexed { index, c ->
                    if (index > 0) append("[ \\t]*")
                    append(Regex.escape(c.toString()))
                }
                append("(?![A-Za-z0-9])")
            }
            value = runCatching {
                Regex(pattern, RegexOption.IGNORE_CASE).replace(value) { word }
            }.getOrDefault(value)
        }
        return value
    }
}
