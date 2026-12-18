/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** G83：纯数字串的中文数量词读法。 */
class NumberQuantitiesTest {

    @Test
    fun singleDigitReadsAsItsCharacter() {
        assertEquals(listOf("一"), NumberQuantities.suggest("1"))
        assertEquals(listOf("九"), NumberQuantities.suggest("9"))
    }

    @Test
    fun tensDropTheLeadingOne() {
        assertEquals(listOf("十"), NumberQuantities.suggest("10"))
        assertEquals(listOf("十二"), NumberQuantities.suggest("12"))
        assertEquals(listOf("二十"), NumberQuantities.suggest("20"))
        assertEquals(listOf("九十九"), NumberQuantities.suggest("99"))
    }

    @Test
    fun hundredsKeepASingleZeroForSkippedPlaces() {
        assertEquals(listOf("一百"), NumberQuantities.suggest("100"))
        assertEquals(listOf("一百零五"), NumberQuantities.suggest("105"))
        assertEquals(listOf("一百一十"), NumberQuantities.suggest("110"))
        assertEquals(listOf("一百二十"), NumberQuantities.suggest("120"))
    }

    @Test
    fun thousandsReadPlaceByPlace() {
        assertEquals(listOf("一千零五"), NumberQuantities.suggest("1005"))
        assertEquals(listOf("一千零一十"), NumberQuantities.suggest("1010"))
        assertEquals(listOf("二千零二十六", "两千零二十六"), NumberQuantities.suggest("2026"))
    }

    @Test
    fun tenThousandsUseTheWanUnit() {
        assertEquals(listOf("一万"), NumberQuantities.suggest("10000"))
        assertEquals(listOf("一万二千三百四十五"), NumberQuantities.suggest("12345"))
        assertEquals(listOf("十万"), NumberQuantities.suggest("100000"))
        assertEquals(listOf("十一万"), NumberQuantities.suggest("110000"))
        assertEquals(listOf("十万零一"), NumberQuantities.suggest("100001"))
    }

    @Test
    fun hundredMillionsUseTheYiUnitAndNeverCrash() {
        assertEquals(listOf("一亿"), NumberQuantities.suggest("100000000"))
        assertEquals(
            listOf("一亿二千三百四十五万六千七百八十九"),
            NumberQuantities.suggest("123456789")
        )
        assertEquals(listOf("一亿零一千"), NumberQuantities.suggest("100001000"))
        assertEquals(listOf("一亿零一万"), NumberQuantities.suggest("100010000"))
        assertEquals(
            listOf("九亿九千九百九十九万九千九百九十九"),
            NumberQuantities.suggest("999999999")
        )
    }

    @Test
    fun liangVariantOnlyBeforeHundredThousandWanAndYi() {
        assertEquals(listOf("二百", "两百"), NumberQuantities.suggest("200"))
        assertEquals(listOf("二万", "两万"), NumberQuantities.suggest("20000"))
        // 二十万不能读成“两十万”。
        assertEquals(listOf("二十万"), NumberQuantities.suggest("200000"))
        assertEquals(listOf("二亿", "两亿"), NumberQuantities.suggest("200000000"))
    }

    @Test
    fun leadingZeroIsNotHandled() {
        assertTrue(NumberQuantities.suggest("0").isEmpty())
        assertTrue(NumberQuantities.suggest("0123").isEmpty())
        assertTrue(NumberQuantities.suggest("00").isEmpty())
    }

    @Test
    fun moreThanNineDigitsReturnsEmpty() {
        assertTrue(NumberQuantities.suggest("1234567890").isEmpty())
        assertTrue(NumberQuantities.suggest("9999999999").isEmpty())
    }

    @Test
    fun nonNumericInputReturnsEmpty() {
        assertTrue(NumberQuantities.suggest("").isEmpty())
        assertTrue(NumberQuantities.suggest("12a").isEmpty())
        assertTrue(NumberQuantities.suggest("十二").isEmpty())
    }

    @Test
    fun maxLimitsTheResult() {
        assertEquals(listOf("二百"), NumberQuantities.suggest("200", max = 1))
        assertTrue(NumberQuantities.suggest("200", max = 0).isEmpty())
    }
}
