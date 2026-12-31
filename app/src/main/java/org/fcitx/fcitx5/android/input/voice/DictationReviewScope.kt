// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Review the complete Chinese return only. Never change or hide a candidate. */
internal object DictationReviewScope {
    private const val number = "[0-9０-９零〇一二三四五六七八九十百千万两]"
    private const val quantity = "(?<![第.点：:/±+-])(?<!$number)($number{1,8}) *"
    private val slot = Regex(quantity +
        "(?:个(?:备选|候选|可选)?(?:时段|时间段|时间点|时间|时刻|日期|档期|钟点)|段时间)" +
        "(?=[ ，,。！？!?；;、：:]|都|也|中|内|任|可|供|能|均|选|分别|之一|之中|$)")
    private val occurrences = Regex(quantity + "次(?![方幂要品序数级日生元])")

    private fun slotBecameCount(source: String, result: String): Boolean {
        if ('次' !in result) return false
        val a = slot.findAll(source).singleOrNull() ?: return false
        val b = occurrences.findAll(result).singleOrNull() ?: return false
        // Do not infer correspondence if there were already counted events
        // or the result still contains a set of scheduling options.
        if (occurrences.containsMatchIn(source) || slot.containsMatchIn(result)) return false
        // Singular expressions such as 一段时间 may be idiomatic. Ignore
        // zero-prefixed codes and do not infer how mixed numerals are read.
        val amount = a.groupValues[1]
        if (amount[0] in "0０〇零" || (amount.length == 1 && amount[0] in "1１一")) return false
        return amount.replace('两', '二') == b.groupValues[1].replace('两', '二')
    }

    private val question = Regex("谁|哪|何时|几|多少|什么|怎么|为何|为什么|是否|能否|请问|难道|能不能|是不是|[吗呢吧么嘛]")
    private val literal = Regex("标点|句号|问号|感叹号|叹号|口令|密码|账号|代码|编号|验证码|序列号|保留|照写|格式")
    private val hour = Regex(
        "([一-鿿]{0,40}(?:上午|下午|早上|晚上|中午))([一二两三四五六七八九十]{1,2}|1[0-2]|[1-9])" +
            "点((?![零〇一二两三四五六七八九十半分秒])[一-鿿]{0,32}。?)"
    )
    private val hours = listOf("", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二")

    // Only the final Chinese period or the spelling of a single explicit
    // hour may differ. Do not strip punctuation or convert numbers generally.
    fun notationOnly(source: String, result: String): Boolean {
        if (source.length !in 2..64 || result.length > 65) return false
        if (literal.containsMatchIn(source)) return false
        if (result.length == source.length + 1 && result.endsWith('。') && result.startsWith(source)) {
            return source.all { it in '一'..'鿿' } && !question.containsMatchIn(source)
        }
        if (source.count { it == '点' } != 1 || result.count { it == '点' } != 1) return false
        val a = hour.matchEntire(source)?.groupValues ?: return false
        val b = hour.matchEntire(result)?.groupValues ?: return false
        if (a[1] != b[1] || a[3] != b[3]) return false
        val arabic = a[2].toIntOrNull() ?: b[2].toIntOrNull() ?: return false
        val han = if (a[2][0].isDigit()) b[2] else a[2]
        return hours[arabic] == han || (arabic == 2 && han == "两")
    }

    private val attribution = Regex(
        "([一-鿿]{1,8}?)(说过|说道|说|问过|问|提到|透露|表示|回复|认为|声称)" +
            "[ ，,：:]*(我这边|我这里|我这儿)(?:已经|正在|还没|还在|打算|计划|愿意|可以|能够|需要|应该|必须|会|要|将|想|能|已)" +
            "[一-鿿0-9 ]{1,48}[。！？!?]?"
    )
    private val ownership = listOf("我的", "我们的", "咱们的", "我方的")

    // An indirect report may use "my side" for a group. Require both
    // a newly assigned owner of the reporter and a narrower reported subject.
    private fun changedAttribution(source: String, result: String): Boolean {
        val prefix = ownership.firstOrNull { result.startsWith(it) } ?: return false
        if (ownership.any { source.startsWith(it) }) return false
        val report = attribution.matchEntire(source) ?: return false
        return result == prefix + source.replaceRange(requireNotNull(report.groups[3]).range, "我")
    }

    // A negative can move to the other clause without changing the count of
    // negatives or the order of verbs. Compare the two payloads by permission,
    // not by position. Reordering two complete clauses preserves their meaning.
    private val permission = Regex("不可以|不允许|不能|不许|不准|不可|不得|不要|禁止|请勿|可以|允许")

    private fun permissions(text: String): Pair<String, String>? {
        val markers = permission.findAll(text).take(3).toList()
        if (markers.size != 2) return null
        val (a, b) = markers
        fun positive(word: String) = word == "可以" || word == "允许"
        if (positive(a.value) == positive(b.value)) return null
        val first = text.substring(a.range.last + 1, b.range.first).trim(' ', '，', ',', '；', ';')
        val second = text.substring(b.range.last + 1).trimEnd('。', '！', '!', '？', '?').trim()
        if (first.isEmpty() || second.isEmpty() || first == second) return null
        return if (positive(a.value)) first to second else second to first
    }

    private val sequence = Regex("([一-鿿0-9]{0,16}?)先([一-鿿0-9]{1,24}?)[，, ]*(?:再|然后|接着)([一-鿿0-9]{1,24})[。！？!?]?")
    private val directed = Regex("([一-鿿]{1,6}?)(帮助|拜托|委托|要求|提醒|通知|邀请|请|帮|替|让|叫)([一-鿿0-9]{1,40}[。！？!?]?)")

    private fun reversed(source: String, result: String): Boolean {
        val old = permissions(source)
        if (old != null && permissions(result) == (old.second to old.first)) return true
        if ('先' in source) {
            val a = sequence.matchEntire(source)?.groupValues
            val b = sequence.matchEntire(result)?.groupValues
            if (a != null && b != null && a[1] == b[1] && a[2] != a[3] && a[2] == b[3] && a[3] == b[2]) return true
        }
        // The participants trade places around an asymmetric verb. Require
        // the same verb and exact task, without inferring names or pronouns.
        val a = directed.matchEntire(source)?.groupValues ?: return false
        val b = directed.matchEntire(result)?.groupValues ?: return false
        return a[1] != b[1] && a[2] == b[2] && a[3].startsWith(b[1]) && b[3].startsWith(a[1]) &&
            a[3].drop(b[1].length) == b[3].drop(a[1].length)
    }

    // Opposite operations, not a list of all action verbs. Only the operation
    // may differ. Synonyms on the same side are not evidence of a reversal.
    private val directions = mapOf(
        "开启" to 1, "打开" to 1, "关闭" to -1, "关上" to -1,
        "入场" to 2, "进场" to 2, "离场" to -2, "退场" to -2,
        "寄出" to 3, "发出" to 3, "收到" to -3, "接收" to -3,
        "借出去" to 4, "借出" to 4, "借回来" to -4, "借入" to -4
    )
    private val operation = Regex(directions.keys.joinToString("|"))

    private fun oppositeOperation(source: String, result: String): Boolean {
        val a = operation.find(source) ?: return false
        val b = operation.find(result) ?: return false
        return directions.getValue(a.value) == -directions.getValue(b.value) &&
            source.replaceRange(a.range, b.value) == result
    }

    // Require both sides of a short slot to stay exactly the same. Do not
    // flag a shortened name or a shared noun stem as a clear replacement.
    private val roles = listOf(
        Regex("([一-鿿0-9]{0,16}由)([一-鿿]{2,6}?)((?:负责|保管|代办|审批|主持|审核)[一-鿿0-9]{0,24}[。！？!?]?)"),
        Regex("([一-鿿0-9]{0,16}[与跟])([一-鿿]{2,6}?)((?:见面|碰头|会面|商量|协商)[一-鿿0-9]{0,24}[。！？!?]?)"),
        Regex("([一-鿿0-9]{0,16}[从在])([一-鿿]{2,10}?)((?:出发|启程|集合|装车|卸车|装货|卸货|上车|下车|开会)[。！？!?]?)"),
        Regex("([一-鿿0-9]{0,16}(?:带上|带齐|携带|拿走|取走))([一-鿿]{2,8})([。！？!?]?)"),
        Regex("()([一-鿿]{2,6}?)((?:说|问|提到|表示|认为|声称)[一-鿿0-9]{1,32}[。！？!?]?)")
    )

    private val here = setOf("这里", "这儿", "此地", "此处", "这边")
    private val there = setOf("那里", "那儿", "彼地", "彼处", "那边")

    private fun replacedRole(source: String, result: String): Boolean = roles.any { pattern ->
        val a = pattern.matchEntire(source)?.groupValues ?: return@any false
        val b = pattern.matchEntire(result)?.groupValues ?: return@any false
        if (a[1] != b[1] || a[3] != b[3] || a[2] == b[2]) return@any false
        val left = a[2]
        val right = b[2]
        // Without an unchanged predicate following the noun we cannot
        // distinguish an expanded description from a different object.
        if (a[3].none { it.isLetter() } && left.length != right.length) return@any false
        val place = a[1].endsWith('从') || a[1].endsWith('在')
        if (place && ((left in here && right in here) || (left in there && right in there))) return@any false
        if (left.none { it in right }) return@any true
        if (left.length != right.length) return@any false
        val index = left.indices.singleOrNull { left[it] != right[it] } ?: return@any false
        if (index == 1 && left.length == 2 && left[0] in "小老") return@any true
        place && left[index] in "东西南北" && right[index] in "东西南北"
    }

    fun changed(source: String, result: String): Boolean =
        slotBecameCount(source, result) || changedAttribution(source, result) ||
            (source.length <= 96 && result.length <= 96 &&
                (reversed(source, result) || oppositeOperation(source, result) || replacedRole(source, result)))
}
