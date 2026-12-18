package org.fcitx.fcitx5.android.input.candidates

internal object NineKeyExactReading {
    const val LIMIT = 24

    data class Request(
        val epoch: Long,
        val session: Long,
        val connection: Any,
        val edit: Long,
        val code: String,
        val reading: String,
    )

    fun eligible(code: String, reading: String?, syllableCount: Int, encode: (String) -> String): Boolean =
        syllableCount == 1 && reading != null && reading.isNotEmpty() &&
            reading.all { it in 'a'..'z' } && code.isNotEmpty() && encode(reading) == code

    /** Keep the syllable table's common-character order, including polyphones. */
    fun prioritize(chars: List<String>, mixed: List<String>, explicit: Boolean): List<String> {
        if (chars.isEmpty()) return mixed
        if (explicit) return chars
        return (chars.take(14) + mixed + chars).distinct()
    }

    fun withAlternate(words: List<String>, alternate: String): List<String> {
        if (alternate in words.take(3)) return words
        return words.filterNot { it == alternate }.toMutableList().apply { add(minOf(2, size), alternate) }
    }

    /** Keep the first strip intact. Extra readings are only for an unfiltered digit run. */
    fun diversify(words: List<String>, alternatives: List<String>): List<String> {
        if (alternatives.isEmpty()) return words
        val head = words.take(5)
        return (head + alternatives.filterNot { it in head }.take(14) + words.drop(5)).distinct()
    }

    // A conversation prior only breaks ties among characters already licensed by these digits.
    // Keep the table leader and at least one alternate reading accessible without paging.
    internal const val EVERYDAY = "的我你是了不在有和就都他她要也这那吗好干到去想能上来给说没还个把下看吧会很对做让可以过为多大中后里点见什么先时间现再跟啊呢哦哪谁怎知道开打出发回家吃喝买等走听问用事请前今天明早晚谢钱车路工作学手机字新心长得着真太小一些起玩拿才已找带分两别更高快爱喜欢生活感情老爸妈卖风雨山水月日"

    fun alternativeWindow(words: List<String>): List<String> {
        if (words.size <= 14) return words
        val common = words.filter { it.length == 1 && it[0] in EVERYDAY }
        val surnames = words.filter { it.length == 1 && it[0] in "王李张刘陈杨黄赵吴周徐孙马朱胡林郭何高罗郑梁谢宋唐许韩冯邓曹彭曾肖田董潘袁蔡蒋余杜叶程魏苏吕丁任沈姚卢姜崔钟" }
        return (words.take(4) + common.take(6) + surnames + common + words).distinct().take(14)
    }

    fun conversational(words: List<String>, alternatives: List<String>): List<String> {
        if (alternatives.isEmpty() || words.isEmpty()) return words
        val pool = (alternatives + words.take(14)).distinct()
        val head = LinkedHashSet<String>()
        head.add(words.first())
        pool.asSequence().filter { it.length == 1 && it[0] in EVERYDAY }
            .sortedBy { EVERYDAY.indexOf(it[0]) }.take(5).forEach { if (head.size < 5) head.add(it) }
        if (head.size == 1) return words
        head.addAll(words)
        return head.toList()
    }

    fun matchesCharacter(word: String, reading: String, exact: Collection<String>?, primary: String?): Boolean =
        if (exact != null) word in exact else primary == reading

    fun current(request: Request, epoch: Long, session: Long, connection: Any?, edit: Long,
                code: String, reading: String?): Boolean =
        request.epoch == epoch && request.session == session && request.connection === connection &&
            request.edit == edit && request.code == code && request.reading == reading

    fun consumesWhole(code: String, reading: String?, currentCode: String,
                      extraCode: String?, extraReading: String?, words: List<String>, text: String): Boolean =
        code.isNotEmpty() && code == currentCode && code == extraCode && reading != null &&
            reading == extraReading && text in words
}
