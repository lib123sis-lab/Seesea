/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * G57：纯数字 / 数字+ASCII 单位 → 「数量换算」候选。
 *
 * 只做两件**可解释**的事，且每件都有硬边界：
 *
 * 1. 中文数量级：整数 ≥ 一万时给一条 `1.5万` / `1.23亿`。四位数以下不换算——`1500`
 *    本来就是最自然的写法，再给一条 `0.15万` 只是噪声。一万以下如果用户真想看千分位，
 *    那是 [org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateFormatSuggestions]
 *    的活。
 * 2. 常见单位中英对照：`100km` → `100公里`、`5kg` → `5千克`、`2h` → `2小时`。只认
 *    [UNITS] 里的表，表外的一律不猜（`100mph`、`5xyz` 什么都不给）。数字后最多 3 个
 *    ASCII 字母，且整串必须完整匹配，`100kmh` 不会被截成 `km`。
 *
 * 刻意**不做**的事：
 * - 不做汇率/单位间真实换算（英制→公制、美元→人民币）：没有可信的离线数据源，猜错比不做
 *   更糟，需求也明确说宁可不做。
 * - 不做「中文单位 → 英文」（`100公里` → `100km`）：输入侧只约定 ASCII 后缀，中文串不是
 *    本通道的形状。
 * - 不做小数位 > 2 的换算：`1.234km` 的读法依赖四舍五入口径，直接不出。
 *
 * 纯 Kotlin、无 Android 依赖（与 [NumberQuantities]/[PhoneCompletion] 一致），JVM 单测
 * 直接覆盖规则与边界。
 */
internal object UnitConversionSuggestions {

    enum class Kind {
        /** 纯数字 → 中文数量级（`1000000` → `100万`）。 */
        MAGNITUDE,

        /** 数字 + ASCII 单位 → 数字 + 中文单位（`100km` → `100公里`）。 */
        UNIT,
    }

    data class Suggestion(val text: String, val kind: Kind)

    data class ContextualUnit(val display: String, val replacement: String)

    // Thirteen integral digits, a decimal separator, two fractional digits and a boundary.
    const val ADJACENT_CONTEXT_LIMIT = 17

    /** 默认/硬上限 2 条：需求规定「最多 2 条」，候选条宽度也不允许更多。 */
    const val MAX = 2

    /** 数量级换算的下限（含）：一万。低于它不换算，见类注释。 */
    const val MAGNITUDE_MIN = 10_000L

    /**
     * 数值上界（含）：10^12。`> 10^12` 的整数不再给「万/亿」写法——再往上要进位到
     * 「万亿」，日常输入里没有可读的写法，硬凑只会像乱码。
     */
    const val MAX_VALUE = 1_000_000_000_000L

    private const val WAN = 10_000L
    private const val YI = 100_000_000L

    /**
     * 单字母单位，**大小写敏感**：`m` 是米，但 `M` 更常被读成「百万」；`t` 是吨，`T` 是
     * 特斯拉/太字节。分不清就不认，宁可不给。
     */
    private val SINGLE_LETTER_UNITS: Map<String, String> = mapOf(
        "m" to "米",
        "g" to "克",
        "t" to "吨",
        "h" to "小时",
        "s" to "秒",
        "l" to "升",
        // 升的规范符号是大写 L，保留这一种写法。
        "L" to "升",
    )

    /**
     * 多字母单位，**大小写不敏感**：`km`/`KM`/`Km` 都是公里（这类缩写没有大小写歧义）。
     */
    private val MULTI_LETTER_UNITS: Map<String, String> = mapOf(
        "km" to "公里",
        "cm" to "厘米",
        "mm" to "毫米",
        "kg" to "千克",
        "mg" to "毫克",
        "min" to "分钟",
        "ml" to "毫升",
    )

    /** 整串形状：整数 + 可选 ≤2 位小数 + 可选 ≤3 个 ASCII 字母单位。 */
    private val SHAPE = Regex("""^([0-9]+)(?:\.([0-9]{1,2}))?([A-Za-z]{0,3})$""")

    /**
     * @param input 当前 preedit（或九键数字串）：`1000000`、`1.5kg`、`100km` 这类形状。
     * @param max 最多返回几条，硬顶在 [MAX]。
     * @param literalDigits 与 [org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateFormatSuggestions]
     *   的约定一致：九键的 digit buffer 同时是拼音 T9 编码，拼音里不存在 0/1 两个键，所以
     *   只有含 0/1 的串才能当字面数字。26 键的字面 preedit 传 true。
     * @param hasDateTimeChip 同一文本已经出了日期/时间 format chip 时传 true：数字串这时更
     *   可能是日期（`20261125`），数量读法（`2026.11万`）几乎一定是错的，直接让位。
     */
    fun suggest(
        input: String,
        max: Int = MAX,
        literalDigits: Boolean = true,
        hasDateTimeChip: Boolean = false,
    ): List<Suggestion> {
        if (max <= 0 || hasDateTimeChip) return emptyList()
        val cap = minOf(max, MAX)
        val raw = input.trim()
        if (raw.isEmpty()) return emptyList()
        // T9 编码里 0/1 不是字母键，出现其中任意一个才证明这是字面数字串。
        if (!literalDigits && raw.none { it == '0' || it == '1' }) return emptyList()

        val match = SHAPE.matchEntire(raw) ?: return emptyList()
        val intPart = match.groupValues[1]
        val fracPart = match.groupValues[2].takeIf { it.isNotEmpty() }
        val unitToken = match.groupValues[3]

        // 前导 0 不是「数量」：`0100` 更可能是编号/验证码，不换算。
        if (intPart.length > 1 && intPart[0] == '0') return emptyList()
        val value = intPart.toLongOrNull() ?: return emptyList()
        if (value > MAX_VALUE) return emptyList()

        // 有单位后缀时，单位必须认识；不认识就整条不出（不是只砍掉单位部分）。
        val chineseUnit = if (unitToken.isEmpty()) null else chineseUnitOf(unitToken) ?: return emptyList()

        val out = ArrayList<Suggestion>(cap)
        if (chineseUnit == null) {
            if (fracPart == null && value >= MAGNITUDE_MIN) {
                addMagnitude(out, value, suffix = "", cap)
            }
            return out
        }

        // 一. 数字原样 + 中文单位：`100km` → `100公里`。这条是「翻译」，永远排第一。
        val plainNumber = normalizeNumber(intPart, fracPart)
        out += Suggestion(plainNumber + chineseUnit, Kind.UNIT)
        // 二. 数量级 + 中文单位：`10000km` → 再给一条 `1万公里`（更短、更好读）。
        if (fracPart == null && value >= MAGNITUDE_MIN) {
            addMagnitude(out, value, suffix = chineseUnit, cap)
        }
        return out
    }

    /** 单位 suffix 是否在表里（用于让调用方判断「这个串还值不值得继续」，单测也用它）。 */
    fun knownUnit(token: String): Boolean = chineseUnitOf(token) != null

    /** Offers a unit name without changing a number that the editor already committed. */
    fun contextualUnit(before: String, suffix: String): ContextualUnit? {
        val unit = chineseUnitOf(suffix) ?: return null
        var start = before.length
        while (start > 0 && before[start - 1] in "0123456789.") start--
        // A full context slice needs a leading boundary. An adjacent letter, identifier or sign
        // would make the scanned digits only part of a larger token.
        if (start == 0 && before.length == ADJACENT_CONTEXT_LIMIT) return null
        if (start > 0 && before[start - 1].let { it in 'A'..'Z' || it in 'a'..'z' || it.isDigit() || it in "_.+-" }) return null
        val number = before.substring(start)
        if (suggest(number + suffix, max = 1).firstOrNull()?.kind != Kind.UNIT) return null
        return ContextualUnit(number + unit, unit)
    }

    private fun chineseUnitOf(token: String): String? {
        if (token.length == 1) return SINGLE_LETTER_UNITS[token]
        return MULTI_LETTER_UNITS[token.lowercase()]
    }

    /**
     * 追加 `1.5万` / `1.23亿`（可选再接单位）。小数最多 2 位、**截断**不进位：宁可显示
     * `1.23万` 而不是四舍五入成 `1.24万`，截断的结果永远不超过真实值，不会把数字说大。
     */
    private fun addMagnitude(
        out: MutableList<Suggestion>,
        value: Long,
        suffix: String,
        cap: Int,
    ) {
        if (out.size >= cap) return
        val unit = if (value >= YI) YI else WAN
        val unitName = if (value >= YI) "亿" else "万"
        val text = scaled(value, unit) + unitName + suffix
        if (out.any { it.text == text }) return
        out += Suggestion(text, Kind.MAGNITUDE)
    }

    /** `value / unit` 的十进制写法，最多两位小数，去掉尾随的 0。 */
    private fun scaled(value: Long, unit: Long): String {
        val hundredths = value * 100 / unit
        val whole = hundredths / 100
        val frac = (hundredths % 100).toInt()
        return when {
            frac == 0 -> whole.toString()
            frac % 10 == 0 -> "$whole.${frac / 10}"
            frac < 10 -> "$whole.0$frac"
            else -> "$whole.$frac"
        }
    }

    /** `5.50` → `5.5`、`5.00` → `5`：单位换算不改变数值，只去掉无意义的尾随 0。 */
    private fun normalizeNumber(intPart: String, fracPart: String?): String {
        if (fracPart == null) return intPart
        val trimmed = fracPart.trimEnd('0')
        return if (trimmed.isEmpty()) intPart else "$intPart.$trimmed"
    }
}
