/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyFormatCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清单 3：实体/格式候选（日期、电话、分组数字、邮箱、年份）。 */
class NineKeyFormatCandidatesTest {

    private fun single(input: String): Pair<String, String> {
        val result = NineKeyFormatCandidates.candidates(input)
            .filterNot { it.second == NineKeyFormatCandidates.Actions.QUANTITY }
        assertEquals("expected exactly one non-quantity candidate for <$input>", 1, result.size)
        return result.first()
    }

    @Test
    fun literalDigitsAlsoSpawnQuantityReadings() {
        // G83：用户确实按了数字键时，1–9 位数字串先给中文数量词，再给日期/年份。
        assertEquals(
            listOf(
                "二千零二十六万一千一百二十三",
                "两千零二十六万一千一百二十三",
                "2026-11-23"
            ),
            NineKeyFormatCandidates.candidates("20261123").map { it.first }
        )
        assertEquals(
            listOf("二千零二十六", "两千零二十六", "2026年"),
            NineKeyFormatCandidates.candidates("2026").map { it.first }
        )
        // 数量词最多三条，且始终排在格式候选之前。
        assertTrue(
            NineKeyFormatCandidates.candidates("20261123")
                .take(2).all { it.second == NineKeyFormatCandidates.Actions.QUANTITY }
        )
    }

    @Test
    fun quantityReadingsRequireLiteralDigits() {
        // 2026 含 0（不可能是拼音），但调用方没确认是字面数字时仍然只给年份，不给读法。
        assertEquals(
            listOf("2026年" to NineKeyFormatCandidates.Actions.YEAR),
            NineKeyFormatCandidates.candidates("2026", literalDigits = false)
        )
    }

    @Test
    fun validDateBecomesIsoDate() {
        assertEquals("2026-11-23" to NineKeyFormatCandidates.Actions.DATE, single("20261123"))
    }

    @Test
    fun invalidDateIsNotGroupedBelowTheGroupingThreshold() {
        // 8 位数字串在九键里按拼音处理；非法日期也不该因此变成数字 chip（数量词读法可以出现）。
        assertTrue(
            NineKeyFormatCandidates.candidates("20260230")
                .none { it.second == NineKeyFormatCandidates.Actions.DATE }
        )
    }

    @Test
    fun mobileNumberBecomesDialCandidate() {
        assertEquals("拨打 13812345678" to NineKeyFormatCandidates.Actions.PHONE, single("13812345678"))
    }

    @Test
    fun fourDigitYearBecomesYearCandidate() {
        assertEquals("2026年" to NineKeyFormatCandidates.Actions.YEAR, single("2026"))
    }

    @Test
    fun plainNumbersAreGroupedByThree() {
        // 12 位起才分组：5–11 位的数字串在九键里是拼音（944826 = xihuan），不能出数字 chip。
        assertEquals("123,456,789,012" to NineKeyFormatCandidates.Actions.NUMBER, single("123456789012"))
        assertTrue(
            NineKeyFormatCandidates.candidates("12345")
                .none { it.second == NineKeyFormatCandidates.Actions.NUMBER }
        )
    }

    @Test
    fun pinyinLengthDigitRunsDoNotGetANumberChip() {
        // 九键调用方传 literalDigits=false；同样的串按字面数字解释时可以给数量词。
        assertEquals(
            emptyList<Pair<String, String>>(),
            NineKeyFormatCandidates.candidates("944826", literalDigits = false)
        )
        assertEquals(
            emptyList<Pair<String, String>>(),
            NineKeyFormatCandidates.candidates("6364636432", literalDigits = false)
        )
    }

    @Test
    fun atSignBecomesEmailCandidate() {
        assertEquals("发邮件" to NineKeyFormatCandidates.Actions.EMAIL, single("a@b"))
    }

    @Test
    fun invalidInputsProduceNoCandidates() {
        assertTrue(NineKeyFormatCandidates.candidates("").isEmpty())
        assertTrue(NineKeyFormatCandidates.candidates("12ab").isEmpty())
        assertTrue(NineKeyFormatCandidates.candidates("1234567890123456789").isEmpty())
        assertTrue(NineKeyFormatCandidates.candidates("2026-11-23").isEmpty())
    }

    @Test
    fun formattedChineseDateIsRecognizedAndNormalized() {
        assertEquals("3月5日" to NineKeyFormatCandidates.Actions.DATE, single("3月5日"))
        assertEquals("3月5日" to NineKeyFormatCandidates.Actions.DATE, single("03月05号"))
        assertEquals("2026年3月5日" to NineKeyFormatCandidates.Actions.DATE, single("2026年3月5日"))
        // 没写年份也校验日期真实存在：2 月只有 28/29 天。
        assertTrue(NineKeyFormatCandidates.candidates("2月30日").isEmpty())
        assertEquals("2月29日" to NineKeyFormatCandidates.Actions.DATE, single("2月29日"))
    }

    @Test
    fun colonTimeIsRecognizedWithRangeChecks() {
        assertEquals("14:30" to NineKeyFormatCandidates.Actions.TIME, single("14:30"))
        // 全角冒号同样是用户会打出来的形态。
        assertEquals("9:05" to NineKeyFormatCandidates.Actions.TIME, single("9：05"))
        assertTrue(NineKeyFormatCandidates.candidates("24:00").isEmpty())
        assertTrue(NineKeyFormatCandidates.candidates("12:60").isEmpty())
    }

    @Test
    fun amountTextKeepsTheCurrencySuffix() {
        assertEquals("12.5元" to NineKeyFormatCandidates.Actions.AMOUNT, single("12.5元"))
        assertEquals("12.5元" to NineKeyFormatCandidates.Actions.AMOUNT, single("¥12.5"))
        // 没有 `元` 但有小数点时也按金额补全（含小数点的串不可能是九键拼音缓冲）。
        assertEquals("12.5元" to NineKeyFormatCandidates.Actions.AMOUNT, single("12.5"))
        assertEquals("12元" to NineKeyFormatCandidates.Actions.AMOUNT, single("12元"))
        assertTrue(NineKeyFormatCandidates.candidates("12.345元").isEmpty())
    }

    @Test
    fun yearTextWithSuffixIsRecognized() {
        assertEquals("2026年" to NineKeyFormatCandidates.Actions.YEAR, single("2026年"))
        assertTrue(NineKeyFormatCandidates.candidates("1899年").isEmpty())
    }

    @Test
    fun nineKeyBufferIsNeverReadAsALiteralNumber() {
        // 真机事故：zhendehaoyonglema 归一化成 17 位 T9 数字串后被当成千分位金额。
        // 九键的 buffer 只是拼音编码，调用方必须传 literalDigits=false。
        val pinyinDigits = "94363342696645362"
        assertTrue(NineKeyFormatCandidates.candidates(pinyinDigits, literalDigits = false).isEmpty())
        // 含 0/1 的串不可能是拼音，仍按数字处理，但字面数字确认与否决定要不要给数量词读法。
        assertEquals(1, NineKeyFormatCandidates.candidates("20261123", literalDigits = false).size)
        // 同一串在“确实是数字”的语境下也照常工作，并额外给数量词。
        assertEquals(3, NineKeyFormatCandidates.candidates("20261123", literalDigits = true).size)
    }
}
