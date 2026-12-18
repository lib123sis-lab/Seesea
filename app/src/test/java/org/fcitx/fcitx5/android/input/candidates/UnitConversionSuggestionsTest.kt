/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G57 数量/单位换算的规则与边界。每个用例对应需求里的一条「给 / 不给」，规则改了就红。
 */
class UnitConversionSuggestionsTest {

    private fun texts(
        input: String,
        max: Int = UnitConversionSuggestions.MAX,
        literalDigits: Boolean = true,
        hasDateTimeChip: Boolean = false,
    ) = UnitConversionSuggestions.suggest(
        input,
        max = max,
        literalDigits = literalDigits,
        hasDateTimeChip = hasDateTimeChip,
    ).map { it.text }

    // ---------- 数量级：给 ----------

    @Test
    fun millionBecomesHundredWan() {
        assertEquals(listOf("100万"), texts("1000000"))
    }

    @Test
    fun tenThousandBecomesOneWan() {
        assertEquals(listOf("1万"), texts("10000"))
    }

    @Test
    fun wanKeepsAtMostTwoDecimals() {
        // 12345 / 10000 = 1.2345，截断到 1.23（不进位，不把数字说大）。
        assertEquals(listOf("1.23万"), texts("12345"))
        assertEquals(listOf("1.5万"), texts("15000"))
        assertEquals(listOf("9.99万"), texts("99999"))
    }

    @Test
    fun yiTierTakesOverFromHundredMillion() {
        assertEquals(listOf("1亿"), texts("100000000"))
        assertEquals(listOf("1.5亿"), texts("150000000"))
        assertEquals(listOf("1.23亿"), texts("123456789"))
    }

    @Test
    fun exactlyMaxValueIsAllowed() {
        // 10^12 是上界（含）：一万亿 = 10000 亿。
        assertEquals(listOf("10000亿"), texts("1000000000000"))
    }

    // ---------- 数量级：不给 ----------

    @Test
    fun belowTenThousandIsNotSuggested() {
        // 四位数以下不换算：`1500` 本身就是最自然的写法，`0.15万` 只是噪声。
        assertTrue(texts("1500").isEmpty())
        assertTrue(texts("1000").isEmpty())
        assertTrue(texts("9999").isEmpty())
        assertTrue(texts("0").isEmpty())
    }

    @Test
    fun aboveMaxValueIsNotSuggested() {
        assertTrue(texts("1000000000001").isEmpty())
        assertTrue(texts("9999999999999").isEmpty())
    }

    @Test
    fun moreThanTwoDecimalsIsNotSuggested() {
        assertTrue(texts("1.234").isEmpty())
        assertTrue(texts("12.345").isEmpty())
    }

    @Test
    fun decimalWithoutUnitIsNotSuggested() {
        // 小数只有在同时给了单位（`1.5kg`）时才有换算意义。
        assertTrue(texts("1.5").isEmpty())
        assertTrue(texts("0.5").isEmpty())
    }

    @Test
    fun leadingZeroIsNotTreatedAsQuantity() {
        // 前导 0 更像编号/验证码，不换算。
        assertTrue(texts("010000").isEmpty())
    }

    // ---------- 单位：给 ----------

    @Test
    fun commonUnitsAreTranslated() {
        assertEquals(listOf("100公里"), texts("100km"))
        assertEquals(listOf("5千克"), texts("5kg"))
        assertEquals(listOf("2小时"), texts("2h"))
        assertEquals(listOf("1.5千克"), texts("1.5kg"))
        assertEquals(listOf("30分钟"), texts("30min"))
        assertEquals(listOf("2.5毫升"), texts("2.5ml"))
    }

    @Test
    fun unitTextKeepsTypeAndDropsTrailingZeros() {
        assertEquals(listOf("5.5千克"), texts("5.50kg"))
        assertEquals(listOf("5千克"), texts("5.00kg"))
    }

    @Test
    fun multiLetterUnitsIgnoreCase() {
        assertEquals(listOf("2公里"), texts("2KM"))
        assertEquals(listOf("2千克"), texts("2Kg"))
    }

    @Test
    fun magnitudeIsAddedOnTopOfUnitTranslation() {
        // 读法优先（短 → 长）：先给原样的 `10000公里`，再给更短的 `1万公里`。
        assertEquals(listOf("10000公里", "1万公里"), texts("10000km"))
        // 上限收到 1 时保留第一条（原样翻译），数量级读法是加餐。
        assertEquals("10000公里", texts("10000km", max = 1).single())
    }

    // ---------- 单位：不给 ----------

    @Test
    fun unknownUnitIsNotGuessed() {
        assertTrue(texts("100mph").isEmpty())
        assertTrue(texts("5xyz").isEmpty())
        assertTrue(texts("100kmh").isEmpty())
        // 单字母大小写敏感：`M` 更常被读成「百万」，不猜成「米」。
        assertTrue(texts("1M").isEmpty())
        assertTrue(texts("1T").isEmpty())
    }

    @Test
    fun plainTextIsIgnored() {
        assertTrue(texts("abc").isEmpty())
        assertTrue(texts("").isEmpty())
        assertTrue(texts("   ").isEmpty())
        assertTrue(texts("100 公里").isEmpty())
    }

    // ---------- 去重 / 上限 / 九键 ----------

    @Test
    fun dateTimeFormatChipWins() {
        // 同一文本已经读出日期/时间时，数量读法（`2026.11万`）几乎一定是错的。
        assertTrue(texts("20261125", hasDateTimeChip = true).isEmpty())
        assertTrue(texts("1230", hasDateTimeChip = true).isEmpty())
        // 反证：没有日期 chip 时，同一串确实会被当数量。
        assertEquals(listOf("2026.11万"), texts("20261125"))
    }

    @Test
    fun nineKeyPinyinCodesAreNotQuantities() {
        // 九键 6 位纯拼音 T9 编码（无私字 0/1）不能当数字：`943633` 是 6 个字母键。
        assertTrue(texts("943633", literalDigits = false).isEmpty())
        // 含 0/1 的九键串（拼音里没有这两个键）才是字面数字。
        assertEquals(listOf("94.36万"), texts("943633", literalDigits = true))
        assertEquals(listOf("1万"), texts("10000", literalDigits = false))
    }

    @Test
    fun hardCapIsTwoSuggestions() {
        assertEquals(2, texts("10000km", max = 99).size)
        assertEquals(1, texts("10000km", max = 1).size)
        assertTrue(texts("10000km", max = 0).isEmpty())
    }

    @Test
    fun kindsDistinguishMagnitudeFromUnit() {
        val magnitude = UnitConversionSuggestions.suggest("1000000").single()
        assertEquals(UnitConversionSuggestions.Kind.MAGNITUDE, magnitude.kind)
        val unit = UnitConversionSuggestions.suggest("100km").single()
        assertEquals(UnitConversionSuggestions.Kind.UNIT, unit.kind)
    }

    @Test
    fun knownUnitMatchesTheTranslationTable() {
        assertTrue(UnitConversionSuggestions.knownUnit("km"))
        assertTrue(UnitConversionSuggestions.knownUnit("KG"))
        assertTrue(UnitConversionSuggestions.knownUnit("h"))
        assertTrue(!UnitConversionSuggestions.knownUnit("M"))
        assertTrue(!UnitConversionSuggestions.knownUnit("mph"))
    }

    @Test
    fun adjacentUnitsPreserveTheCommittedNumericSpelling() {
        assertEquals(UnitConversionSuggestions.ContextualUnit("100公里", "公里"),
            UnitConversionSuggestions.contextualUnit("全程100", "km"))
        assertEquals(UnitConversionSuggestions.ContextualUnit("1.50千克", "千克"),
            UnitConversionSuggestions.contextualUnit("1.50", "kg"))
    }

    @Test
    fun adjacentUnitsRejectIdentifiersTruncationAndUnknownSymbols() {
        listOf("x100", "1.2.3", " 0100", "12345678901234567", "-100").forEach {
            assertEquals(null, UnitConversionSuggestions.contextualUnit(it, "km"))
        }
        assertEquals(null, UnitConversionSuggestions.contextualUnit("100", "mph"))
    }
}
