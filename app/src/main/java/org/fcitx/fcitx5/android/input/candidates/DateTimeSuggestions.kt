/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * G59：日期/时间推算候选。用户打「明天下午3点」「周五」「下周一」这类短语时，给一枚**具体**
 * 日期/时间 chip（`11月8日 周六`、`明天 15:00`），点一下就把「推算结果」写进输入框，省掉
 * 自己去翻日历。
 *
 * ## 认什么
 *
 * - 相对日：`今天` / `明天` / `后天`；
 * - 星期：`周X`（含 `周天`，等价 `周日`）、`这周X`、`下周X`；
 * - 显式日期：`M月d日` / `M月d号`（只接受当年日历日，`13月`、`2月30日` 一律不认）；
 * - 可选时间后缀：`上午/下午/晚上` + `H点` / `H点MM` / `H点MM分` / `H:MM`；
 * - 只有时间（`下午3点`、`15:00`、`3点`）也算：给「今天/明天 15:00」，已过点就落到明天。
 *
 * 日与时间可以只给一半，但至少给一半：`明天`、`周五`、`3点` 都能出，纯 `下午` 不行。
 *
 * ## 输出格式（与项目既有写法一致）
 *
 * - 具体日期：`M月d日 周X`（如 `11月8日 周六`，月/日不补前导 0，星期用「周」）；
 * - 具体日期 + 时间：`11月8日 周六 15:00`；
 * - 今天/明天/后天 + 时间：保留相对词，`明天 15:00`（短、且用户刚说过「明天」，没必要再算日期）；
 * - 只有时间：`今天 15:00` / `明天 09:00`（24 小时制，两位小时，与
 *   [org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateFormatSuggestions] 的
 *   `HH:mm` 一致）；
 * - 今天/明天/后天不带时间：仍然落到具体日期（`11月5日 周四`）——chip 的价值就是「是哪天」，
 *   回显一个「今天」等于没做。
 *
 * ## 不猜（一律 null）
 *
 * - 空串/全是空白、含任何 ASCII 字母（`mingtian`、`明天pm`）、含不认识的字（`明天中午3点`）；
 * - 小时不在 0–23（`25点`）、分钟不在 0–59（`3:75`）、月份不在 1–12（`13月8日`）、
 *   日历上不存在的日期（`2月30日`）；
 * - 中文数字小时（`三点`）：只认 ASCII 数字，读法没有歧义才给；
 * - `晚上12点`：可能是今天 0 点也可能是明天 0 点，歧义直接不出；
 * - 解析结果离「今天」超过 ±[MAX_DAYS] 天（防御性边界，见 [withinWindow]）；
 * - 整串必须从头到尾是一种形状，`明天后天`、`周八`、`下周` 都不出。
 *
 * ## 星期语义（三条都是确定的，不是猜）
 *
 * - 裸 `周X`：从今天（含）往后第一个 `周X`。周一三五都在未来，周五当天说「周五」就是今天。
 * - `这周X`：本 ISO 周（周一开头）里的那个 `周X`，**可以在过去**（周四说「这周三」= 本周三）。
 * - `下周X`：下一个 ISO 周里的那个 `周X`，所以从周一说「下周一」是 +7 天而不是 +0。
 *
 * ## G59-接线
 *
 * 本版**只交付内核 + 单测，没有接线**，原因是这一版没有能喂进中文短语的入口：
 *
 * 1. 候选条组装处（`HorizontalCandidateComponent.enhanceWithAux`，[UnitConversionSuggestions] 就在
 *    那里被调用）拿到的 `preedit`/`lastCode` 是 **26 键的剩余拼音或九键数字串**
 *    （`onInputPanelUpdate` 已经把已上屏汉字前缀剥掉，见 `PreeditRemainder`）。本内核要求整串
 *    是中文形状，拼音串必然 null——接上去是一行永远不触发的死代码。
 * 2. 唯一真正见过中文短语的地方是 `FcitxInputMethodService.commitText` 的 `payload`（上屏出口），
 *    但那时候选条已经收起了，chip 没有展示位。
 *
 * 期望的接线方式（等有中文 preedit 的场景再加，三步，与 G57/G84 的接法一致）：
 *
 * 1. 在 `enhanceWithAux` 里 `UnitConversionSuggestions.suggest(...)` 之后追加一条：
 *    `DateTimeSuggestions.suggest(raw, System.currentTimeMillis())?.let { append(it, CandidateChipType.FORMAT) }`；
 * 2. `raw` 必须是「用户看到的那段中文」而不是拼音；上限 1 条（本内核签名就只返回 `String?`，
 *    调用方不需要再截断）；
 * 3. 反例防护：`append` 自带去重与 `suppressedAuxChips` 过滤，长按菜单「移除」对它会照常生效。
 *
 * 纯 Kotlin、无 Android 依赖（与 [UnitConversionSuggestions]/[NumberQuantities] 一致），
 * `now` 与 `zone` 都从参数进来，单测可以用固定时刻覆盖跨月/跨年/已过点回落。
 */
internal object DateTimeSuggestions {

    /**
     * 推算窗口：结果必须落在「今天 ± 365 天」内（含边界）。再远的日期不是用户此刻想问的，
     * 而且年份一旦不确定，写出来的 chip 就是错的。
     */
    const val MAX_DAYS = 365L

    /** 相对日词：这类词带时间时保留原词（`明天 15:00`），不带时间时落地成具体日期。 */
    private val RELATIVE_DAYS = arrayOf("今天", "明天", "后天")

    /** 星期字形 → ISO day-of-week（周一=1 … 周日=7）；`周天` 与 `周日` 同义。 */
    private const val WEEK_CHARS = "一二三四五六日"

    /** 日部分的形状：相对日 / 这周X / 下周X / 周X / M月d日。 */
    private val DAY_TOKEN = "(今天|明天|后天|这周[一二三四五六日天]|下周[一二三四五六日天]|周[一二三四五六日天]|[0-9]{1,2}月[0-9]{1,2}[日号])"

    /** 时间部分的形状：可选上下午 + `H:MM` 或 `H点[MM[分]]`。 */
    private val TIME_TOKEN = "((?:上午|下午|晚上)?(?:[0-9]{1,2}:[0-9]{2}|[0-9]{1,2}点(?:[0-9]{1,2}分?)?))"

    /** 日 + 可选时间；整串匹配（[Regex.matchEntire]），所以前后不会漏进别的字。 */
    private val WITH_DAY = Regex(DAY_TOKEN + TIME_TOKEN + "?")

    /** 只有时间。 */
    private val TIME_ONLY = Regex(TIME_TOKEN)

    /** 时间拆解：group1 = 上下午/晚上，group2 = 小时，group3 = 冒号后的分，group4 = 点后的分。 */
    private val TIME_SHAPE =
        Regex("(上午|下午|晚上)?([0-9]{1,2})(?::([0-9]{2})|点(?:([0-9]{1,2})分?)?)?")

    /** 显式日期拆解：`11月8日` / `11月8号`。 */
    private val MONTH_DAY = Regex("([0-9]{1,2})月([0-9]{1,2})[日号]")

    /**
     * 把一段中文短语推成一条具体日期/时间。
     *
     * @param raw 用户输入的整串（本内核不接收拼音）：「明天下午3点」「周五」「下周一」「3点」。
     * @param now 当前时刻的 epoch millis；时区换算和「已过点」判断都用它，方便单测固定。
     * @param zone 目标时区，默认设备时区。
     * @return chip 文本，或 `null`（无法解析/不猜/超窗口，见类注释）。
     */
    fun suggest(raw: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // 含 ASCII 字母就不是中文日期短语（`mingtian`、`明天pm`）；先挡掉，省得进正则里兜圈子。
        if (text.any { it in 'a'..'z' || it in 'A'..'Z' }) return null

        val nowZoned = Instant.ofEpochMilli(now).atZone(zone)
        val today = nowZoned.toLocalDate()

        val withDay = WITH_DAY.matchEntire(text)
        if (withDay != null) {
            val dayToken = withDay.groupValues[1]
            val timeToken = withDay.groupValues[2]
            val date = dayOf(dayToken, today) ?: return null
            if (!withinWindow(today, date)) return null
            val time = if (timeToken.isEmpty()) null else timeOf(timeToken) ?: return null
            return when {
                time == null -> label(date)
                // 用户已经说了「明天」，再算成「11月6日」反而要多读一步；只有相对词才这样保留。
                dayToken in RELATIVE_DAYS -> "$dayToken ${clock(time)}"
                else -> "${label(date)} ${clock(time)}"
            }
        }

        val timeOnly = TIME_ONLY.matchEntire(text) ?: return null
        val time = timeOf(timeOnly.groupValues[1]) ?: return null
        // 「3点」不带日子：今天还没到就今天，已经过点就明天（明天永远在窗口内，但仍走一遍守卫）。
        return if (LocalDateTime.of(today, time).isAfter(nowZoned.toLocalDateTime())) {
            "今天 ${clock(time)}"
        } else {
            val tomorrow = today.plusDays(1)
            if (!withinWindow(today, tomorrow)) return null
            "明天 ${clock(time)}"
        }
    }

    /**
     * 推算窗口的唯一定义（[MAX_DAYS] 天，含边界）。单独暴露是因为 [suggest] 的语法本身
     * 造不出「离今天超过一年」的输入（`M月d日` 按当年解释），窗口只能在这一层测。
     */
    internal fun withinWindow(today: LocalDate, target: LocalDate): Boolean {
        val days = ChronoUnit.DAYS.between(today, target)
        return days in -MAX_DAYS..MAX_DAYS
    }

    /** 日部分 → 具体日期。返回 null 表示形状对但值非法（`13月8日`、`2月30日`）。 */
    private fun dayOf(token: String, today: LocalDate): LocalDate? {
        val todayDow = today.dayOfWeek.value
        return when {
            token == "今天" -> today
            token == "明天" -> today.plusDays(1)
            token == "后天" -> today.plusDays(2)
            token.startsWith("下周") -> {
                val target = weekValue(token.last()) ?: return null
                // 下一个 ISO 周的周 X：本周剩下的天数 + target。
                today.plusDays((7 - todayDow + target).toLong())
            }
            token.startsWith("这周") -> {
                val target = weekValue(token.last()) ?: return null
                // 本 ISO 周的周 X：允许负数（本周一在周四看就是「过去」）。
                today.plusDays((target - todayDow).toLong())
            }
            token.startsWith("周") -> {
                val target = weekValue(token.last()) ?: return null
                // 从今天（含）往后第一个周 X：今天就是周 X 时差 0，不会绕到下周。
                today.plusDays(((target - todayDow + 7) % 7).toLong())
            }
            else -> explicitDate(token, today.year)
        }
    }

    /** `一`…`六` → 1…6，`日`/`天` → 7。 */
    private fun weekValue(char: Char): Int? = when (char) {
        '日', '天' -> 7
        else -> WEEK_CHARS.indexOf(char).takeIf { it >= 0 }?.let { it + 1 }
    }

    /** `11月8日` 按**当年**解释；月份/日历日非法直接 null，不做「大概几月」的猜测。 */
    private fun explicitDate(token: String, year: Int): LocalDate? {
        val match = MONTH_DAY.matchEntire(token) ?: return null
        val month = match.groupValues[1].toIntOrNull() ?: return null
        val day = match.groupValues[2].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        return try {
            LocalDate.of(year, month, day)
        } catch (e: DateTimeException) {
            null
        }
    }

    /**
     * 时间部分 → 当天时刻。小时先按 0–23 校验（`25点` 在这里就死），再套上下午/晚上：
     *
     * - `上午12点` = 12:00（需求明确；`12点` 本身就读作中午）；
     * - `下午/晚上 H点`（H 为 1–11）+12，`下午3点` = 15:00；
     * - `下午/晚上` 后已经写了 13–23 的 24 小时制（`下午15点`）就按原样；
     * - `晚上12点` 歧义（今天 0 点还是明天 0 点）→ null。
     */
    private fun timeOf(token: String): LocalTime? {
        val match = TIME_SHAPE.matchEntire(token) ?: return null
        val prefix = match.groupValues[1]
        val hour = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23) return null
        val minute = when {
            match.groupValues[3].isNotEmpty() -> match.groupValues[3].toInt()
            match.groupValues[4].isNotEmpty() -> match.groupValues[4].toInt()
            else -> 0
        }
        if (minute !in 0..59) return null
        val normalized = when (prefix) {
            "下午" -> if (hour in 1..11) hour + 12 else hour
            "晚上" -> when {
                hour == 12 -> return null
                hour in 1..11 -> hour + 12
                else -> hour
            }
            else -> hour
        }
        return LocalTime.of(normalized, minute)
    }

    /** `2026-11-08` → `11月8日 周日`（项目惯例：月/日不补 0，星期用「周」）。 */
    private fun label(date: LocalDate): String {
        val week = WEEK_CHARS[date.dayOfWeek.value - 1]
        return "${date.monthValue}月${date.dayOfMonth}日 周$week"
    }

    /** `HH:mm`，与 format chip 的 `%02d:%02d` 一致。 */
    private fun clock(time: LocalTime): String =
        String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)
}
