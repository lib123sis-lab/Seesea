/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * G59 日期/时间推算的规则与边界。`now` 固定成 [NOW]（2026-11-05 10:00 Asia/Shanghai，周四），
 * 时区固定成 [ZONE]，所以跨月、已过点、周日/周天这些判断都不会随时间漂。
 */
class DateTimeSuggestionsTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    /** 2026-11-05T02:00Z = 2026-11-05 10:00（周四）。 */
    private val now = Instant.parse("2026-11-05T02:00:00Z").toEpochMilli()

    private fun suggest(raw: String, at: Long = now, z: ZoneId = zone) =
        DateTimeSuggestions.suggest(raw, at, z)

    // ---------- 相对日 ----------

    @Test
    fun todayBecomesConcreteDate() {
        // 只给「今天」也要落到具体日期：chip 的价值就是「是哪天」。
        assertEquals("11月5日 周四", suggest("今天"))
    }

    @Test
    fun tomorrowAndDayAfterBecomeConcreteDates() {
        assertEquals("11月6日 周五", suggest("明天"))
        assertEquals("11月7日 周六", suggest("后天"))
    }

    // ---------- 星期 ----------

    @Test
    fun bareWeekdayIsTheNextOccurrence() {
        // 从今天（含）往后第一个：今天是周四，周四就是今天，周五是明天，周三只能下周。
        assertEquals("11月5日 周四", suggest("周四"))
        assertEquals("11月6日 周五", suggest("周五"))
        assertEquals("11月11日 周三", suggest("周三"))
    }

    @Test
    fun sundayAndTianAreTheSameDay() {
        assertEquals("11月8日 周日", suggest("周日"))
        assertEquals("11月8日 周日", suggest("周天"))
    }

    @Test
    fun thisWeekMayPointIntoThePast() {
        // 「这周」指本 ISO 周（周一开头）：周四说「这周三」是昨天，不是下周三。
        assertEquals("11月4日 周三", suggest("这周三"))
        assertEquals("11月8日 周日", suggest("这周日"))
        assertEquals("11月5日 周四", suggest("这周四"))
    }

    @Test
    fun nextWeekSkipsToTheFollowingIsoWeek() {
        // 今天周四 → 下一个 ISO 周是 11/9–11/15。
        assertEquals("11月9日 周一", suggest("下周一"))
        assertEquals("11月15日 周日", suggest("下周日"))
    }

    @Test
    fun nextWeekCrossesMonth() {
        // 2026-11-30 10:00 周一：下周一是 12/7，本周日是 12/6，两个都跨月。
        val monday = Instant.parse("2026-11-30T02:00:00Z").toEpochMilli()
        assertEquals("12月7日 周一", suggest("下周一", at = monday))
        assertEquals("12月6日 周日", suggest("这周日", at = monday))
        assertEquals("12月2日 周三", suggest("后天", at = monday))
    }

    @Test
    fun zoneSelectsTheCalendarDay() {
        // 同一时刻，上海已经是 11/6 凌晨，UTC 还是 11/5 傍晚。
        val at = Instant.parse("2026-11-05T18:00:00Z").toEpochMilli()
        assertEquals("11月6日 周五", suggest("今天", at = at, z = ZoneId.of("Asia/Shanghai")))
        assertEquals("11月5日 周四", suggest("今天", at = at, z = ZoneId.of("UTC")))
    }

    // ---------- 时间后缀 ----------

    @Test
    fun relativeDayKeepsItsWordWhenATimeIsGiven() {
        // 用户已经说了「明天」，chip 就保留这个词，不再多算一步日期。
        assertEquals("明天 15:00", suggest("明天下午3点"))
        assertEquals("明天 15:00", suggest("明天15:00"))
        assertEquals("明天 09:00", suggest("明天上午9点"))
        assertEquals("后天 21:00", suggest("后天晚上9点"))
    }

    @Test
    fun colonTimeIsAccepted() {
        assertEquals("11月6日 周五 15:30", suggest("周五15:30"))
        assertEquals("11月9日 周一 08:05", suggest("下周一08:05"))
    }

    @Test
    fun dottedMinutesAreAccepted() {
        // `H点`、`H点MM`、`H点MM分` 三种写法读起来没有歧义，都给。
        assertEquals("明天 03:00", suggest("明天3点"))
        assertEquals("明天 03:30", suggest("明天3点30"))
        assertEquals("明天 03:30", suggest("明天3点30分"))
    }

    @Test
    fun morningNoonIsTwelve() {
        // 需求点名的口径：`上午12点` = 12:00，不是 00:00。
        assertEquals("今天 12:00", suggest("上午12点"))
    }

    @Test
    fun afternoonThreeIsFifteen() {
        assertEquals("今天 15:00", suggest("下午3点"))
        // 已经写了 24 小时制就不再 +12。
        assertEquals("今天 15:00", suggest("下午15点"))
    }

    @Test
    fun eveningNineIsTwentyOne() {
        assertEquals("今天 21:00", suggest("晚上9点"))
        assertEquals("今天 21:00", suggest("晚上21点"))
    }

    // ---------- 只有时间：已过点回落 ----------

    @Test
    fun elapsedTimeFallsBackToTomorrow() {
        // 现在是 10:00：9:30 已经过了 → 明天；15:00 还没到 → 今天。
        assertEquals("明天 09:30", suggest("9:30"))
        assertEquals("今天 15:00", suggest("15:00"))
        assertEquals("明天 03:00", suggest("3点"))
        assertEquals("明天 09:00", suggest("上午9点"))
        assertEquals("明天 00:30", suggest("0:30"))
    }

    @Test
    fun exactNowCountsAsElapsed() {
        // 正好 10:00 说「10点」：等于现在，按「已过」处理落到明天（不会给一个立刻就过期的时间）。
        assertEquals("明天 10:00", suggest("10点"))
    }

    // ---------- 显式月日 ----------

    @Test
    fun explicitMonthDayIsResolved() {
        assertEquals("11月8日 周日", suggest("11月8日"))
        assertEquals("11月8日 周日", suggest("11月8号"))
        // 月/日不补前导 0：`1月3日` 写成 `1月3日`，不是 `01月03日`。
        assertEquals("1月3日 周六", suggest("1月3日"))
    }

    @Test
    fun explicitMonthDayWithTime() {
        assertEquals("11月8日 周日 15:00", suggest("11月8日15:00"))
        assertEquals("11月8日 周日 09:00", suggest("11月8日上午9点"))
    }

    // ---------- 不猜 ----------

    @Test
    fun invalidHourIsRejected() {
        assertNull(suggest("25点"))
        assertNull(suggest("明天25点"))
        assertNull(suggest("24:00"))
        assertNull(suggest("明天99:99"))
    }

    @Test
    fun invalidMinuteIsRejected() {
        assertNull(suggest("3:75"))
        assertNull(suggest("明天3点75分"))
    }

    @Test
    fun invalidMonthOrDayIsRejected() {
        assertNull(suggest("13月8日"))
        assertNull(suggest("0月1日"))
        // 2026 是平年，2/29 也不存在；2/30 更不存在。
        assertNull(suggest("2月30日"))
        assertNull(suggest("2月29日"))
    }

    @Test
    fun ambiguousEveningTwelveIsRejected() {
        // 「晚上12点」可能是今天 0 点也可能是明天 0 点，歧义不猜。
        assertNull(suggest("晚上12点"))
    }

    @Test
    fun plainLettersAreRejected() {
        assertNull(suggest("mingtian"))
        assertNull(suggest("明天pm"))
        assertNull(suggest("3pm"))
    }

    @Test
    fun emptyOrUnshapedInputIsRejected() {
        assertNull(suggest(""))
        assertNull(suggest("   "))
        assertNull(suggest("明天后天"))
        assertNull(suggest("周八"))
        assertNull(suggest("下周"))
        assertNull(suggest("明天中午3点"))
        assertNull(suggest("三点"))
        assertNull(suggest("明天下午"))
    }

    // ---------- 窗口 ----------

    @Test
    fun windowIsPlusMinus365Days() {
        val today = LocalDate.of(2026, 11, 5)
        assertTrue(DateTimeSuggestions.withinWindow(today, today.plusDays(365)))
        assertTrue(DateTimeSuggestions.withinWindow(today, today.minusDays(365)))
        assertTrue(!DateTimeSuggestions.withinWindow(today, today.plusDays(366)))
        assertTrue(!DateTimeSuggestions.withinWindow(today, today.minusDays(366)))
    }
}
