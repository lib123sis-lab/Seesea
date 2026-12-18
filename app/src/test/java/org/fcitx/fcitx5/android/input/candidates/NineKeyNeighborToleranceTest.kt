/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyNeighborToleranceTest {

    @Test
    fun adjacencyTableMatchesPhysicalLayout() {
        assertEquals(listOf('2', '4'), NineKeyNeighborTolerance.neighbors('1'))
        assertEquals(listOf('1', '3', '5'), NineKeyNeighborTolerance.neighbors('2'))
        assertEquals(listOf('2', '6'), NineKeyNeighborTolerance.neighbors('3'))
        assertEquals(listOf('1', '5', '7'), NineKeyNeighborTolerance.neighbors('4'))
        assertEquals(listOf('2', '4', '6', '8'), NineKeyNeighborTolerance.neighbors('5'))
        assertEquals(listOf('3', '5', '9'), NineKeyNeighborTolerance.neighbors('6'))
        assertEquals(listOf('4', '8'), NineKeyNeighborTolerance.neighbors('7'))
        assertEquals(listOf('5', '7', '9'), NineKeyNeighborTolerance.neighbors('8'))
        assertEquals(listOf('6', '8'), NineKeyNeighborTolerance.neighbors('9'))
    }

    @Test
    fun zeroAndInvalidCharactersHaveNoNeighbors() {
        assertEquals(emptyList<Char>(), NineKeyNeighborTolerance.neighbors('0'))
        assertEquals(emptyList<Char>(), NineKeyNeighborTolerance.neighbors('a'))
        assertEquals(emptyList<Char>(), NineKeyNeighborTolerance.neighbors(' '))
        assertEquals(emptyList<Char>(), NineKeyNeighborTolerance.neighbors('#'))
        assertEquals(emptyList<Char>(), NineKeyNeighborTolerance.neighbors('/'))
        // 全角数字是另一个字符，不在邻接表里。
        assertEquals(emptyList<Char>(), NineKeyNeighborTolerance.neighbors('１'))
    }

    @Test
    fun singleDigitVariantsFollowNeighborOrder() {
        assertEquals(listOf("2", "4"), NineKeyNeighborTolerance.variants("1"))
        assertEquals(listOf("4", "8"), NineKeyNeighborTolerance.variants("7"))
        assertEquals(listOf("2", "4", "6", "8"), NineKeyNeighborTolerance.variants("5"))
    }

    @Test
    fun zeroDigitContributesNoVariants() {
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("0"))
        // 0 本身没有邻键，只有 1 的位置能变；原串 "10" 不在结果里。
        assertEquals(listOf("20", "40"), NineKeyNeighborTolerance.variants("10"))
    }

    @Test
    fun variantsReplaceExactlyOnePositionInLeftToRightOrder() {
        // 位置 0：1 -> 2/4；位置 1：2 -> 1/3/5；位置 2：3 -> 2/6。
        assertEquals(
            listOf("223", "423", "113", "133", "153", "122", "126"),
            NineKeyNeighborTolerance.variants("123", maxVariants = 10),
        )
    }

    @Test
    fun everyVariantDiffersFromOriginalAtExactlyOneDigit() {
        val code = "45678"
        val variants = NineKeyNeighborTolerance.variants(code, maxVariants = 20)
        assertTrue(variants.isNotEmpty())
        for (variant in variants) {
            assertEquals(code.length, variant.length)
            assertEquals(1, variant.indices.count { variant[it] != code[it] })
            assertTrue(variant.all { it in '0'..'9' })
            assertFalse(variant == code)
        }
    }

    @Test
    fun variantsExcludeOriginalString() {
        for (code in listOf("3", "59", "123", "7890")) {
            assertFalse(NineKeyNeighborTolerance.variants(code, maxVariants = 50).contains(code))
        }
    }

    @Test
    fun duplicatesAreRemoved() {
        val variants = NineKeyNeighborTolerance.variants("123456", maxVariants = 50)
        assertTrue(variants.isNotEmpty())
        assertEquals(variants.size, variants.toSet().size)
        assertEquals(variants.distinct(), variants)
    }

    @Test
    fun defaultMaxVariantsTruncates() {
        // 三位串共 7 个变体，默认上限 6 条：按生成顺序保留前 6 条。
        assertEquals(6, NineKeyNeighborTolerance.variants("123").size)
        assertEquals(
            listOf("223", "423", "113", "133", "153", "122"),
            NineKeyNeighborTolerance.variants("123"),
        )
    }

    @Test
    fun explicitMaxVariantsIsRespected() {
        assertEquals(listOf("223"), NineKeyNeighborTolerance.variants("123", maxVariants = 1))
        assertEquals(listOf("223", "423"), NineKeyNeighborTolerance.variants("123", maxVariants = 2))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("123", maxVariants = 0))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("123", maxVariants = -3))
    }

    @Test
    fun maxLengthRejectsOversizedCodes() {
        val twelve = "123456789012"
        assertEquals(12, twelve.length)
        assertTrue(NineKeyNeighborTolerance.variants(twelve, maxVariants = 50).isNotEmpty())

        val thirteen = twelve + "3"
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants(thirteen, maxVariants = 50))
        // 放宽 maxLength 后又可以生成。
        assertTrue(
            NineKeyNeighborTolerance.variants(
                thirteen,
                maxVariants = 50,
                maxLength = 13,
            ).isNotEmpty()
        )
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("12", maxLength = 1))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("12", maxLength = 0))
    }

    @Test
    fun emptyCodeProducesNothing() {
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants(""))
    }

    @Test
    fun nonDigitCodeProducesNothing() {
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("12a"))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("12 3"))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("12-3"))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("１２３"))
        assertEquals(emptyList<String>(), NineKeyNeighborTolerance.variants("123A"))
    }

    @Test
    fun resultIsDeterministic() {
        assertEquals(
            NineKeyNeighborTolerance.variants("987654"),
            NineKeyNeighborTolerance.variants("987654"),
        )
    }

    @Test
    fun triggerThresholdIsZeroHits() {
        assertEquals(0, NineKeyNeighborTolerance.TRIGGER_MIN_HITS)
        assertEquals(6, NineKeyNeighborTolerance.DEFAULT_MAX_VARIANTS)
        assertEquals(12, NineKeyNeighborTolerance.DEFAULT_MAX_LENGTH)
    }
}
