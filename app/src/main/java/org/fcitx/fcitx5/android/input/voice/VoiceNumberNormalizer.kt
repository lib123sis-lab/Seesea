/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * G113: turns spoken Chinese numerals into Arabic digits, keeping the surrounding text intact.
 *
 * Only a numeral run that is provably a number is rewritten:
 *
 * | spoken        | written |
 * |---------------|---------|
 * | 三点五公里     | 3.5公里 |
 * | 二十六个       | 26个    |
 * | 一百二十       | 120     |
 * | 十五           | 15      |
 * | 九万九千九百九十九 | 99999 |
 *
 * ## 不猜边界（任何一条命中就原样保留该片段）
 *
 * 1. 单个汉字数字/单位（一、两、三…、十、零、百、千、万）：这些字在口语里大量作非数量
 *    用法（一下、一起、十分、百分之、千万别、一心一意），没有上下文可以确定是数量。
 * 2. 逐位读数：两个数字字符相邻（二〇二五、一二三、四五六），更像年份/编号而不是一个整数。
 * 3. 超出 0–99999：十万、二十万、亿级，或含“半/几/多/来/余/俩/仨/廿/卅”等不受控字符
 *    （这些字符不在扫描集内，会自然把片段切开，各段按本规则单独判断）。
 * 4. 小数位不是恰好一位：三点一四（两位）、三点（可能是“3 点钟”，也可能是省略的“3.0”）。
 * 5. 口语省位读法：一百二、三千五、两万五。字面是 102/3005/20005，口语是 120/3500/25000，
 *    两种读法都成立且结果不同，一律不转换；写成“一百零二/三千零五/两万零五”才转换。
 * 6. 单位乱序或重复：一百百、十百、百千、千千。
 * 7. 零的位置不合法：零五、一百零零五、结尾的零（一百二十零）。
 * 8. 空片段 / 非汉字数字：不进入本函数。
 *
 * 扫描集只含 零〇一二两三四五六七八九十百千万点，因此“十几”“一百多”“廿”这类混合片段
 * 会被断开，各自落在规则 1/3 上保持原样。
 */
object VoiceNumberNormalizer {

    private const val MAX_INT = 99999

    private const val DIGITS = "零〇一二三四五六七八九"
    private const val SMALL = "[${DIGITS}两十]{1,3}"
    private const val START = "(?<![0-9${DIGITS}两十百千万点])"
    private val date = Regex("${START}(?:([$DIGITS]{4})年)?($SMALL)月($SMALL)([日号])")
    private val clock = Regex("${START}($SMALL)点(半|($SMALL)分(?!钟))")
    private val price = Regex("${START}([${DIGITS}两十百千万]{1,12})(?:点([$DIGITS]{2})元|元(?:([$DIGITS])角(?:([$DIGITS])分)?|零([$DIGITS])分))")

    // Only complete phrases provide enough evidence to override the generic
    // rules below. Keep an isolated year, idioms and uncertain values unchanged.
    private fun contextual(text: String): String {
        var value = text
        if ('月' in value) value = date.replace(value) { m ->
            val (_, year, month, day, suffix) = m.groupValues
            val y = year.fold(0) { acc, digit -> acc * 10 + plainDigit(digit)!! }
            val mo = parseInt(month) ?: return@replace m.value
            val d = parseInt(day) ?: return@replace m.value
            val maxDay = when (mo) {
                2 -> if (y % 400 == 0 || (y % 4 == 0 && y % 100 != 0)) 29 else 28
                4, 6, 9, 11 -> 30
                else -> 31
            }
            if ((year.isNotEmpty() && y !in 1000..9999) || mo !in 1..12 || d !in 1..maxDay) m.value
            else (if (year.isEmpty()) "" else "${y}年") + "${mo}月$d$suffix"
        }
        if ('点' in value) value = clock.replace(value) { m ->
            val h = parseInt(m.groupValues[1]) ?: return@replace m.value
            if (h !in 0..23) return@replace m.value
            if (m.groupValues[2] == "半") return@replace "${h}点半"
            val raw = m.groupValues[3]
            val minutes = if (raw.length == 2 && plainDigit(raw[0]) == 0) plainDigit(raw[1]) else parseInt(raw)
            if (minutes == null || minutes !in 0..59) m.value else "${h}点${minutes.toString().padStart(2, '0')}分"
        }
        if ('元' in value) value = price.replace(value) { m ->
            val amount = parseInt(m.groupValues[1]) ?: return@replace m.value
            val fraction = m.groupValues[2].ifEmpty {
                m.groupValues[3].ifEmpty { "零" } + m.groupValues[4].ifEmpty { m.groupValues[5].ifEmpty { "零" } }
            }
            "$amount.${plainDigit(fraction[0])}${plainDigit(fraction[1])}元"
        }
        return value
    }

    fun normalize(text: String): String = normalizeRuns(contextual(text))

    private fun normalizeRuns(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            if (!isNumeral(text[index])) {
                out.append(text[index])
                index++
                continue
            }
            var end = index + 1
            while (end < text.length && isNumeral(text[end])) end++
            val run = text.substring(index, end)
            // Mixed-script digits without a separator can be one uncertain number. Rewriting
            // only the Chinese portion would silently turn, for example, 1三点五 into 13.5.
            val touchesDigit = (index > 0 && text[index - 1].isDigit()) ||
                (end < text.length && text[end].isDigit())
            // 不猜边界 1：单字片段一律不动，只改写至少两个字的数字串。
            out.append(if (!touchesDigit && run.length >= 2) parseRun(run) ?: run else run)
            index = end
        }
        return out.toString()
    }

    internal fun isNumeral(c: Char): Boolean =
        plainDigit(c) != null || c == '十' || c == '百' || c == '千' || c == '万' || c == '点'

    /** 0..9；零/〇 也是数字字符，但在整数里的作用是占位符，由 [parseInt] 单独处理。 */
    private fun plainDigit(c: Char): Int? = when (c) {
        '零', '〇' -> 0
        '一' -> 1
        '二', '两' -> 2
        '三' -> 3
        '四' -> 4
        '五' -> 5
        '六' -> 6
        '七' -> 7
        '八' -> 8
        '九' -> 9
        else -> null
    }

    /** 小数位只接受 0–9，不接受“两”（口语不说“三点两”）。 */
    private fun fractionDigit(c: Char): Int? = when (c) {
        '零', '〇' -> 0
        '一' -> 1
        '二' -> 2
        '三' -> 3
        '四' -> 4
        '五' -> 5
        '六' -> 6
        '七' -> 7
        '八' -> 8
        '九' -> 9
        else -> null
    }

    private fun parseRun(run: String): String? {
        val dot = run.indexOf('点')
        if (dot >= 0) {
            // 不猜边界 4：只接受恰好一位小数；第二个“点”或空小数位都放弃。
            if (run.indexOf('点', dot + 1) >= 0) return null
            val fraction = run.substring(dot + 1)
            if (fraction.length != 1) return null
            val digit = fractionDigit(fraction[0]) ?: return null
            val integer = parseInt(run.substring(0, dot)) ?: return null
            return "$integer.$digit"
        }
        val value = parseInt(run) ?: return null
        return value.toString()
    }

    /** Validate a delimited date or clock field without rewriting its spelling. */
    internal fun field(s: String): Int? {
        if (s.isEmpty()) return null
        if (s.all { it in '0'..'9' }) return s.toIntOrNull()
        if (s.length == 2 && plainDigit(s[0]) == 0) return plainDigit(s[1])
        return parseInt(s)
    }

    private fun parseInt(s: String): Int? {
        if (s.isEmpty()) return null
        if (s == "零" || s == "〇") return 0
        val wan = s.indexOf('万')
        if (wan >= 0) {
            // 0–99999 只允许“单个非零数字 + 万”；十万、二十万、亿级一律越界（边界 3）。
            if (s.indexOf('万', wan + 1) >= 0) return null
            if (wan != 1) return null
            val head = plainDigit(s[0]) ?: return null
            if (head == 0) return null
            val tail = s.substring(2)
            val rest = if (tail.isEmpty()) 0 else parseUnder10000(tail, true) ?: return null
            val value = head * 10000 + rest
            return if (value in 0..MAX_INT) value else null
        }
        val value = parseUnder10000(s, false) ?: return null
        return if (value in 0..MAX_INT) value else null
    }

    /**
     * Parses 0..9999. [hasHigherUnit] is true when a 万 part was already consumed, which makes a
     * leading 零 (“一万零一”) a legal explicit place-holder.
     */
    private fun parseUnder10000(s: String, hasHigherUnit: Boolean): Int? {
        var value = 0
        var pending: Int? = null
        var lastUnit = 10_000
        var sawUnit = false
        var sawZero = false
        var trailingUnit: Int? = null
        var index = 0
        while (index < s.length) {
            val c = s[index]
            if (c == '零' || c == '〇') {
                // 不猜边界 7：零只能是“单位之后、非零数字之前”的占位符。
                if (pending != null) return null
                if (index + 1 >= s.length) return null
                val next = plainDigit(s[index + 1])
                if (next == null || next == 0) return null
                if (!sawUnit && !hasHigherUnit) return null
                sawZero = true
                index++
                continue
            }
            val digit = plainDigit(c)
            if (digit != null) {
                // 不猜边界 2：两个数字字符相邻不是标准整数写法。
                if (pending != null) return null
                pending = digit
                index++
                continue
            }
            val unit = when (c) {
                '十' -> 10
                '百' -> 100
                '千' -> 1000
                else -> return null
            }
            // 不猜边界 6：单位必须严格递减且不能重复。
            if (unit >= lastUnit) return null
            if (pending == null) {
                // 只有“十”可以省略前导一；“百/千/万”不能单独成数（百分之、千万别）。
                if (unit != 10) return null
                pending = 1
            }
            value += pending * unit
            pending = null
            lastUnit = unit
            trailingUnit = unit
            sawUnit = true
            index++
        }
        if (pending != null) {
            // 不猜边界 5：一百五 / 两万五 这类“末位裸数字”只有在“十”之后或显式“零”之后
            // 才没有歧义；否则口语省位与字面值不同，原样返回。
            // 没有任何单位时只可能是小数整数部分的单字（“三点五”的“三”）：
            // 单字由 normalize 的“至少两个字才改写”规则挡在外面，这里放行是安全的。
            if (!sawUnit && !hasHigherUnit) {
                if (s.length > 1) return null
            } else if (trailingUnit != 10 && !sawZero) {
                return null
            }
            value += pending
        } else if (!sawUnit && !hasHigherUnit) {
            return null
        }
        return value
    }
}
