// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Score reversible deletion spans after recognition. Never insert content. */
internal object FluencyEditor {
    private val weights by lazy {
        FluencyWeights.data.split(' ').associate { it.substringBeforeLast('=') to it.substringAfterLast('=').toInt() }
    }
    private val roles = buildMap {
        FluencyWeights.roles.forEachIndexed { i, words ->
            for (word in words.split(' ')) put(word, i)
        }
    }
    private val pause = Regex("呃+|嗯+|诶+")
    private val excluded = Regex("保留|重复|连说|叠词|口吃|发音|怎么念|叫作|比如|举例|对话|[a-zA-Z0-9]|[？?]$")
    private val stop = Regex("不|没|别|勿|未|非|无|零|两|[一二三四五六七八九十百千万亿]|再见|谢谢|收到|真的|确实|非常|特别|重要|好好|慢慢|赶紧|快点|加油|喜欢|再来|一定|认真|仔细|想想|等一等")
    private val singleton = "我你他她它就也在有要是把给让"
    private val emphasis = Regex("^(?:很|太|特别|真的|非常|真|好|太过|极其|确实|太好|太棒|谢谢|快|对|是的|可以|行|好吧|太难|完全|其实|我爱|我喜欢|越来越|大家|加油|千万|再|再来|拜拜|不错|明白|明天|今天|现在|注意|马上|立刻|快点|请|快去|说|要|需要|必须|赶快|绝对|请问)$")
    private val restart = Regex("^(?:我|你|他|她|它|把|给|让|如果|因为|但是|所以|然后|现在|这个|那个|就是|当时|已经|应该|还有|可以|需要|主要|关于|从|希望|刚才|打算|觉得|麻烦|请|可能|还是|就是|准备|想要|其实|要是|在|这份|那份)")
    private val modal = Regex("^(?:嗯|诶|呃)+[，, ]*(?:对|好|是|行|可以|没错|不要|不|算了|知道|明白|谢谢|收到)")
    private fun score(s: String, start: Int, word: String, repeated: Boolean): Int {
        val kind = if (repeated) "R" else "F"
        val end = start + word.length * if (repeated) 2 else 1
        val before = (if (start < 2) "^" else "") + s.substring(maxOf(0,start-2),start)
        val after = s.substring(end,minOf(s.length,end+2)) + if (end+2 > s.length) "$" else ""
        val w = weights
        var value = w[kind] ?: 0
        fun add(key: String) { value += w[kind + key] ?: 0 }
        fun context(key: String) {
            add(key)
            add(word + key)
        }
        add(minOf(4, word.length).toString())
        add("W$word")
        add("H"+word.first())
        add("T"+word.last())
        context("L"+before.last())
        context("B"+before)
        context("A"+after.first())
        context("N"+after)
        // Back off to a pooled role only for inconclusive lexical evidence.
        if (repeated && value < FluencyWeights.threshold) roles[word]?.let {
            val key = "@$it"
            add(key)
            add(key + "L" + before.last())
            add(key + "A" + after.first())
        }
        return value
    }

    private fun repeated(s: String, i: Int): Int {
        if (s[i] !in '一'..'鿿') return 0
        for (n in minOf(7,(s.length-i-1)/2) downTo 1) {
            if (!s.regionMatches(i,s,i+n,n)) continue
            val w = s.substring(i,i+n)
            val functional = w in roles
            if (n == 1 && (!functional && w[0] !in singleton || s.getOrNull(i+2)==w[0])) continue
            if (n > 1 && (!functional && !restart.containsMatchIn(w) || emphasis.matches(w) || stop.containsMatchIn(w))) continue
            if (s[i+2*n] !in '一'..'鿿' || (n==1 && i>0 && s[i-1] in "你我他她给让跟对看说问找有")) continue
            if (s.regionMatches(i,s,i+2*n,n)) {
                // Score the final pair of a three-word restart. Keep singleton
                // runs and deliberate longer repetitions outside this path.
                if (functional && n > 1 && i + 3*n < s.length && s[i+3*n] in '一'..'鿿' &&
                    !s.regionMatches(i,s,i+3*n,n) && score(s,i+n,w,true) >= FluencyWeights.threshold)
                    return 2*n
                continue
            }
            // Distinguish an actual restart from a word boundary or a place name.
            if (n==1 && ((w=="都" && i>0 && s[i-1] in "成首古") ||
                (w=="还" && i>0 && s[i-1] in "归偿返送借奉") ||
                (w=="被" && s[i+2] in "子套面单褥"))) continue
            if (score(s,i,w,true) >= FluencyWeights.threshold) return n
        }
        return 0
    }

    // Unlike an initial acknowledgement, a single hesitation inside a
    // declarative sentence can be removed even at the end of a clause.
    private val literalPause = Regex("保留|叠词|口吃|发音|怎么念|怎么读|叫作|比如|举例|对话|语气词|哼|嗯嗯|呃呃|打呃|呃逆|(?:说|读|念|写|声|一句|一声|叫|发出)[，, ]?[嗯呃]|[嗯呃](?:了|一声|一下|着|的声音|字|这个字|表示|是什么意思)")
    private val hesitation = Regex("^呃[，, ]?(?=[一-鿿])|(?<=[一-鿿])[嗯呃](?=[一-鿿]|。?$)")

    private val sound = Regex("打呃|呃逆|[嗯呃](?:了一声|了一下|一声|一下|的声音|这个字|是什么意思)")
    fun mentionsPause(s: String) = ('呃' in s || '嗯' in s) && sound.containsMatchIn(s)

    fun trimPauses(s: String): String {
        if (s.length !in 7..220 || ('呃' !in s && '嗯' !in s) || modal.containsMatchIn(s) ||
            literalPause.containsMatchIn(s) || s.any { it in "？?！!：:" } || DictationSpans.hasListHeader(s)) return s
        return s.replace(hesitation, "").takeIf { it.length >= 5 } ?: s
    }

    fun clean(s: String): String {
        if (s.length !in 6..512 || excluded.containsMatchIn(s) || modal.containsMatchIn(s)) return s
        val out = StringBuilder()
        var i = 0
        while (i<s.length) {
            val run = if (s[i] in "嗯呃诶") pause.matchAt(s,i) else null
            if (run != null && i+run.value.length<s.length-1 && s.getOrNull(i+1) !in listOf('哼','哈','嗯') &&
                s.getOrNull(i-1) !in listOf('叫','念','写','说','声','个','了') &&
                score(s,i,s[i].toString(),false) >= FluencyWeights.threshold) {
                i+=run.value.length
                if (i<s.length && s[i] in "，, " && (out.isEmpty() || out.last() in "，, ")) i++
                continue
            }
            val omit = repeated(s,i)
            if (omit>0) i+=omit
            out.append(s[i++])
        }
        return if (out.length>=4 && out.length*3>=s.length*2 && out.length<s.length) out.toString() else s
    }
}
