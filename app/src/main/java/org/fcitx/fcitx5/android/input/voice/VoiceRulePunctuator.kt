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
    private val indirect = Regex("^(?:我|我们|他|她)?(?:也|还)?(?:想知道|知道|不知道|不清楚|不确定|没说|不管|无论|告诉|说明|记得|问过|说过)")
    private val inquiry = Regex("^(?:请问|麻烦问一下|我想请问|能否|可否)|(?:几点|多久|多少钱|哪儿|哪里|怎么办|怎么样|多少人|几号|几岁|谁)(?:了|呀|啊)?$")

    private fun isQuestion(value: String): Boolean {
        val tail = value.substring(value.indexOfLast { it in "。！？!?；;\n" } + 1).trim()
        if (tail.endsWith("吗") || tail.endsWith("呢")) return true
        if (tail.startsWith("请问") || tail.startsWith("能否")) return true
        if (indirect.containsMatchIn(tail)) return false
        if (tail.endsWith("没有") && (tail == "没有" || tail.endsWith("都没有") ||
                tail.endsWith("也没有") || tail.endsWith("并没有") || tail.endsWith("还没有"))) return false
        if (tail.startsWith("什么都") || tail.startsWith("谁都") || tail.startsWith("怎么也")) return false
        return questionEndings.any { tail.endsWith(it) } || questionStarts.any { tail.startsWith(it) } ||
            inquiry.containsMatchIn(tail) || affirmativeQuestion.containsMatchIn(tail)
    }

    private fun chinese(text: String): String {
        var value = applySpoken(text).trimEnd { it != '\n' && it.isWhitespace() }
        value = insertDiscourseCommas(value)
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
            if (shouldComma(out, i, marker.length)) {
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
