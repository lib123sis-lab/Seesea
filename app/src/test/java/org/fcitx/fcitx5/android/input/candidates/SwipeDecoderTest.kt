/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G22 滑行输入内核的行为钉死：几何命中、重复折叠、子序列匹配、长度约束与排序截断。
 *
 * 键位是假的一个 QWERTY 布局：三行 y=0/100/200，行内水平间距 100，第二、三行各右移
 * 50/100，半宽 40。像素值本身没有意义，只用来构造互不重叠的命中矩形。
 */
class SwipeDecoderTest {

    private val keys: List<SwipeDecoder.Key> = buildList {
        val rows = listOf(
            0f to listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
            50f to listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
            100f to listOf("z", "x", "c", "v", "b", "n", "m")
        )
        rows.forEachIndexed { rowIndex, (offset, letters) ->
            letters.forEachIndexed { column, letter ->
                add(
                    SwipeDecoder.Key(
                        letter = letter[0].uppercaseChar(),
                        cx = offset + column * 100f,
                        cy = rowIndex * 100f,
                        halfWidth = 40f
                    )
                )
            }
        }
    }

    private fun at(letter: Char): Pair<Float, Float> {
        val key = keys.first { it.letter.equals(letter, ignoreCase = true) }
        return key.cx to key.cy
    }

    private fun trace(vararg letters: Char): List<Pair<Float, Float>> =
        letters.map { at(it) }

    // ---- lettersFor：几何命中与折叠 ----

    @Test
    fun singleKeyTraceYieldsOneLetter() {
        assertEquals("h", SwipeDecoder.lettersFor(trace('h'), keys))
    }

    @Test
    fun consecutiveKeysKeepTrajectoryOrder() {
        assertEquals("h", SwipeDecoder.lettersFor(trace('h'), keys))
        assertEquals("he", SwipeDecoder.lettersFor(trace('h', 'e'), keys))
        assertEquals("hel", SwipeDecoder.lettersFor(trace('h', 'e', 'l'), keys))
    }

    @Test
    fun reversedTrajectoryIsNotReordered() {
        assertEquals("lh", SwipeDecoder.lettersFor(trace('l', 'h'), keys))
    }

    @Test
    fun repeatedSamplesInsideOneKeyCollapse() {
        val h = at('h')
        val points = listOf(h, h, h, h)
        assertEquals("h", SwipeDecoder.lettersFor(points, keys))
    }

    @Test
    fun longDiagonalAcrossManyKeysDedupesRepeatedLetter() {
        // hello 的真实轨迹会在 l 键上产生多个采样点，只应记一次 l。
        assertEquals("helo", SwipeDecoder.lettersFor(trace('h', 'e', 'l', 'l', 'o'), keys))
    }

    @Test
    fun sameLetterWithOtherLetterBetweenIsKeptTwice() {
        assertEquals("heh", SwipeDecoder.lettersFor(trace('h', 'e', 'h'), keys))
    }

    @Test
    fun pointsOutsideEveryKeyAreIgnored() {
        val points = listOf(at('h'), 5_000f to 5_000f, -500f to -500f, at('e'))
        assertEquals("he", SwipeDecoder.lettersFor(points, keys))
    }

    @Test
    fun allPointsOutsideEveryKeyYieldsEmptyTrace() {
        assertEquals("", SwipeDecoder.lettersFor(listOf(5_000f to 5_000f, -500f to -500f), keys))
    }

    @Test
    fun emptyPointsOrKeysYieldEmptyTrace() {
        assertEquals("", SwipeDecoder.lettersFor(emptyList(), keys))
        assertEquals("", SwipeDecoder.lettersFor(trace('h'), emptyList()))
    }

    @Test
    fun pointExactlyOnKeyBoundaryStillHits() {
        val h = keys.first { it.letter == 'H' }
        val onCorner = (h.cx + h.halfWidth) to (h.cy - h.halfWidth)
        assertEquals("h", SwipeDecoder.lettersFor(listOf(onCorner), keys))
    }

    @Test
    fun outputIsLowercaseRegardlessOfKeyCase() {
        assertEquals("abc", SwipeDecoder.lettersFor(trace('a', 'b', 'c'), keys))
    }

    // ---- shouldDecode：点击与滑行的边界 ----

    @Test
    fun tooFewPointsIsNotASwipe() {
        assertFalse(SwipeDecoder.shouldDecode(trace('h', 'e', 'l')))
    }

    @Test
    fun emptyTraceIsNotASwipe() {
        assertFalse(SwipeDecoder.shouldDecode(emptyList()))
    }

    @Test
    fun smallSpanIsNotASwipe() {
        val points = listOf(0f to 0f, 5f to 5f, 10f to 10f, 23f to 10f)
        assertFalse(SwipeDecoder.shouldDecode(points))
    }

    @Test
    fun horizontalSpanIsASwipe() {
        val points = listOf(0f to 0f, 0f to 0f, 0f to 0f, 100f to 0f)
        assertTrue(SwipeDecoder.shouldDecode(points))
    }

    @Test
    fun verticalSpanIsASwipe() {
        val points = listOf(0f to 0f, 0f to 0f, 0f to 0f, 0f to 100f)
        assertTrue(SwipeDecoder.shouldDecode(points))
    }

    @Test
    fun spanExactlyAtThresholdCountsAsSwipe() {
        val points = listOf(0f to 0f, 24f to 0f, 0f to 0f, 12f to 0f)
        assertTrue(SwipeDecoder.shouldDecode(points))
    }

    @Test
    fun customThresholdsAreRespected() {
        val points = listOf(0f to 0f, 50f to 0f)
        assertFalse(SwipeDecoder.shouldDecode(points, minPoints = 3, minSpanPx = 24f))
        assertTrue(SwipeDecoder.shouldDecode(points, minPoints = 2, minSpanPx = 24f))
        assertFalse(SwipeDecoder.shouldDecode(points, minPoints = 2, minSpanPx = 51f))
    }

    // ---- candidates：子序列约束 ----

    @Test
    fun subsequenceMatchesSkippedLetters() {
        // 轨迹 helo 少了第二个 l，应命中 hello（子序列而非前缀/等长）。
        assertEquals(listOf("hello"), SwipeDecoder.candidates("helo", setOf("hello")))
    }

    @Test
    fun subsequenceIsOrderSensitiveAndCaseInsensitive() {
        assertEquals(listOf("yellow"), SwipeDecoder.candidates("yell", setOf("yellow")))
        assertTrue(SwipeDecoder.candidates("hello", setOf("yellow")).isEmpty())
        assertEquals(listOf("Hello"), SwipeDecoder.candidates("HELO", setOf("Hello")))
    }

    @Test
    fun candidateMustContainTraceInOrderNotJustTheSameLetters() {
        assertEquals(listOf("hello"), SwipeDecoder.candidates("hlo", setOf("hello")))
        assertTrue(SwipeDecoder.candidates("olleh", setOf("hello")).isEmpty())
    }

    @Test
    fun traceLongerThanWordNeverMatches() {
        assertTrue(SwipeDecoder.candidates("hellos", setOf("hello")).isEmpty())
    }

    @Test
    fun lengthDeltaLargerThanFourIsRejected() {
        assertTrue(SwipeDecoder.candidates("abc", setOf("abcdefgh")).isEmpty())
        assertEquals(listOf("abcdefg"), SwipeDecoder.candidates("abc", setOf("abcdefg")))
    }

    @Test
    fun emptyDictionaryYieldsNothing() {
        assertTrue(SwipeDecoder.candidates("hello", emptySet()).isEmpty())
    }

    @Test
    fun emptyOrBlankTraceYieldsNothing() {
        assertTrue(SwipeDecoder.candidates("", setOf("hello")).isEmpty())
        assertTrue(SwipeDecoder.candidates("   ", setOf("hello")).isEmpty())
    }

    @Test
    fun zeroOrNegativeMaxYieldsNothing() {
        assertTrue(SwipeDecoder.candidates("helo", setOf("hello"), max = 0).isEmpty())
        assertTrue(SwipeDecoder.candidates("helo", setOf("hello"), max = -1).isEmpty())
    }

    @Test
    fun resultsAreCappedAtMax() {
        val dictionary = setOf("hello", "helo", "hellos", "heelo", "helio")
        assertEquals(5, SwipeDecoder.candidates("helo", dictionary, max = 100).size)
        assertEquals(3, SwipeDecoder.candidates("helo", dictionary, max = 3).size)
        assertEquals(5, SwipeDecoder.candidates("helo", dictionary).size)
    }

    @Test
    fun equalLengthCandidatesComeFirstThenLexicographic() {
        val dictionary = setOf("hello", "heelo", "helo")
        assertEquals(
            listOf("helo", "heelo", "hello"),
            SwipeDecoder.candidates("helo", dictionary)
        )
    }

    @Test
    fun duplicateCaseVariantsAreCollapsed() {
        val result = SwipeDecoder.candidates("helo", setOf("Hello", "hello", "HELLO"))
        assertEquals(1, result.size)
        assertEquals("hello", result.single().lowercase())
    }
}
