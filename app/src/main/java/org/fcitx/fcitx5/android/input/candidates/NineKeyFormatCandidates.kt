/* SPDX-License-Identifier: LGPL-2.1-or-later */

package org.fcitx.fcitx5.android.input.candidates

/**
 * 清单 3：实体/格式候选。
 *
 * 长数字串往往不是拼音，而是日期、电话号码或需要分组的金额；输入 `@` 则多半是要发邮件。
 * 本对象只做纯文本识别，不依赖 Android、不读资产，输出 `(显示文本, 动作 id)`，由调用方决定
 * 如何渲染与执行（例如把 [Actions.NUMBER] 直接作为上屏文本，[Actions.PHONE] 交给拨号动作）。
 *
 * 输入有两种形态：
 * - 纯数字串（九键数字缓冲，只可能是 2..9）：日期、电话、年份、长数字分组；
 * - 已经带格式字符的文本（符号页、粘贴、语音等来源）：`3月5日`、`14:30`、`12.5元`、`2026年`。
 *   这类文本以前整串被当成非法输入丢掉（只认纯数字），现在按同样规则归一化后出候选。
 *
 * 复杂度：单次 O(串长)，最多返回一个格式候选（G83 起另外在前排最多三条数量词读法）；
 * 一次按键的额外工作是几次字符判断，可忽略。
 */
internal object NineKeyFormatCandidates {

    /** 动作 id 先以字符串常量约定，接入动作层时替换为真实 action。 */
    object Actions {
        const val DATE = "format.date"
        const val PHONE = "format.phone"
        const val NUMBER = "format.number"
        const val EMAIL = "format.email"
        const val YEAR = "format.year"
        const val TIME = "format.time"
        const val AMOUNT = "format.amount"

        /** G83：中文数量词读法（`120` → 一百二十），点击直接上屏该文本。 */
        const val QUANTITY = "format.quantity"
    }

    /**
     * 只给真正的长数字串（12 位以上）加逗号分组。
     *
     * 5–11 位的纯数字在九键里几乎总是拼音串（`mengmengda` = 6364636432、`xihuan` = 944826），
     * 把它们也当成金额候选会在下拉里塞进 `6,364,636,432` / `944,826` 这类数字 chip，
     * 挤占候选位（真机反馈）。日期、电话、年份仍由各自的规则处理，不受此下限影响。
     */
    private const val MIN_GROUPED_DIGITS = 12
    private const val MAX_GROUPED_DIGITS = 18

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2099

    private val CN_DATE = Regex("""^(?:(\d{4})年)?(\d{1,2})月(\d{1,2})[日号]$""")
    private val CN_YEAR = Regex("""^(\d{4})年$""")
    private val COLON_TIME = Regex("""^(\d{1,2})[:：](\d{2})$""")
    private val CURRENCY_AMOUNT = Regex("""^[¥￥]?(\d{1,9})(?:\.(\d{1,2}))?元$""")
    private val DECIMAL_AMOUNT = Regex("""^[¥￥]?(\d{1,9})\.(\d{1,2})$""")

    /**
     * 识别一条文本，返回 `(display, actionId)`。
     *
     * 纯数字：
     * - [literalDigits] 为 true 且 1–9 位：中文数量词读法（`120` -> `一百二十`，G83，最多三条，排在最前）；
     * - 8 位且是合法 `YYYYMMDD`：`2026-11-23`；
     * - 11 位且以 1 开头：`拨打 138...`；
     * - 4 位年份（1900–2099）：`2026年`；
     * - 12–18 位纯数字：每三位一个逗号（`123456789012` -> `123,456,789,012`）；
     * 带格式字符：
     * - `3月5日` / `2026年3月5日`：日期；
     * - `14:30`：时间；
     * - `12.5元` / `¥12.5` / `12.5`：金额；
     * - `2026年`：年份；
     * - 含 `@`：发邮件；
     * - 其它（含字母、空串、超长）：空列表，交给普通候选处理。
     */
    /**
     * @param literalDigits 调用方是否确认 [digits] 就是用户**真的按下的数字键**。
     *   九键布局里 2..9 既可能拼拼音、也可能想打数字，而 `buffer` 永远只是 T9 数字串，
     *   所以九键必须传 false：否则 `zhendehaoyonglema` 归一化成 17 位数字串后会被当成
     *   千分位/金额（真机 `¥94,363,342,696,645,362`）。数字键盘态与上滑直出的数字
     *   不受影响，因为它们根本不走这条通道。
     */
    fun candidates(digits: String, literalDigits: Boolean = true): List<Pair<String, String>> {
        val raw = digits.trim()
        if (raw.isEmpty()) return emptyList()
        if (raw.contains('@')) return listOf("发邮件" to Actions.EMAIL)
        if (!raw.all { it in '0'..'9' }) {
            return formatText(raw)?.let { listOf(it) } ?: emptyList()
        }
        // 拼音串（2..9 的 T9 编码，不含 0/1）在九键里绝不该被读成数字；
        // 含 0/1 的串不可能是拼音，仍按数字处理（日期/电话/年份照常给）。
        if (!literalDigits && raw.none { it == '0' || it == '1' }) return emptyList()

        // G83：只有调用方确认“这就是用户按下的数字键”时才给数量词读法（literalDigits=true），
        // 纯拼音缓冲一律不读数字。读法排在最前（日期/电话之前），最多三条；点击直接上屏标签文本
        // （见 NineKeySentenceKeyboard 的 formatCommit）。
        val out = ArrayList<Pair<String, String>>(4)
        if (literalDigits) {
            NumberQuantities.suggest(raw).forEach { out += it to Actions.QUANTITY }
        }
        when {
            raw.length == 8 -> formatDate(raw)?.let { out += it to Actions.DATE }
            raw.length == 11 && raw[0] == '1' -> out += "拨打 $raw" to Actions.PHONE
            raw.length == 4 -> {
                val year = raw.toIntOrNull()
                if (year != null && year in MIN_YEAR..MAX_YEAR) {
                    out += "${raw}年" to Actions.YEAR
                }
            }
            raw.length in MIN_GROUPED_DIGITS..MAX_GROUPED_DIGITS ->
                out += groupDigits(raw) to Actions.NUMBER
        }
        return out
    }

    /**
     * 已经带 `月/日/年/:/元` 等格式字符的文本，归一化成统一的显示文本。
     * 识别不了（或数值越界）时返回 null，不硬凑候选。
     */
    private fun formatText(raw: String): Pair<String, String>? {
        CN_DATE.matchEntire(raw)?.let { match ->
            val year = match.groupValues[1]
            val month = match.groupValues[2].toIntOrNull() ?: return null
            val day = match.groupValues[3].toIntOrNull() ?: return null
            if (month !in 1..12) return null
            // 没写年份时按闰年算上限，2 月 29 日不误杀。
            val maxDay = daysInMonth(year.toIntOrNull(), month)
            if (day !in 1..maxDay) return null
            val prefix = if (year.isEmpty()) "" else "${year}年"
            return "$prefix${month}月${day}日" to Actions.DATE
        }
        CN_YEAR.matchEntire(raw)?.let { match ->
            val year = match.groupValues[1].toIntOrNull() ?: return null
            if (year !in MIN_YEAR..MAX_YEAR) return null
            return "${year}年" to Actions.YEAR
        }
        COLON_TIME.matchEntire(raw)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return null
            val minute = match.groupValues[2].toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59) return null
            return "$hour:${"%02d".format(minute)}" to Actions.TIME
        }
        CURRENCY_AMOUNT.matchEntire(raw)?.let { match ->
            return amount(match.groupValues[1], match.groupValues[2])
        }
        DECIMAL_AMOUNT.matchEntire(raw)?.let { match ->
            return amount(match.groupValues[1], match.groupValues[2])
        }
        return null
    }

    /** `12` + `5` -> `12.5元`；整数金额保留为 `12元`。去掉整数部分多余的前导零。 */
    private fun amount(integer: String, fraction: String): Pair<String, String> {
        val normalizedInteger = integer.trimStart('0').ifEmpty { "0" }
        val text = if (fraction.isEmpty()) "${normalizedInteger}元" else "${normalizedInteger}.${fraction}元"
        return text to Actions.AMOUNT
    }

    /** `20261123` -> `2026-11-23`；非法月日返回 null（交给数字分组兜底）。 */
    private fun formatDate(raw: String): String? {
        val year = raw.substring(0, 4).toIntOrNull() ?: return null
        val month = raw.substring(4, 6).toIntOrNull() ?: return null
        val day = raw.substring(6, 8).toIntOrNull() ?: return null
        if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12) return null
        if (day !in 1..daysInMonth(year, month)) return null
        return "$year-%02d-%02d".format(month, day)
    }

    /** [year] 为 null 时按闰年处理（最长 29 天），避免 `2月29日` 被误判。 */
    private fun daysInMonth(year: Int?, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        else -> if (year == null || isLeapYear(year)) 29 else 28
    }

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

    /** 从右往左每三位插入一个逗号：`12345` -> `12,345`。 */
    private fun groupDigits(raw: String): String {
        val builder = StringBuilder(raw.length + raw.length / 3)
        for (index in raw.indices) {
            if (index > 0 && (raw.length - index) % 3 == 0) builder.append(',')
            builder.append(raw[index])
        }
        return builder.toString()
    }
}
