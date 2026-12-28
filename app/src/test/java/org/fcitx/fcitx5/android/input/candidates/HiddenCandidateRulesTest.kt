/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenCandidateRulesTest {
    @Test fun localAndIndexedPagesAgreeWithoutLosingSelectionIds() {
        val words = arrayOf("正常", "已隐藏", "👌", "傻屌", "最后")
        val ids = intArrayOf(-700, 4, -21, 51, 6001)
        val hidden = setOf("已隐藏")
        for (offensive in listOf(true, false)) for (emoji in listOf(true, false)) {
            val page = HiddenCandidateRules.visible(words, ids, hidden, offensive, emoji)
            val expected = words.indices.filterNot {
                HiddenCandidateRules.excluded(words[it], hidden, offensive, emoji)
            }
            assertEquals(expected.map { words[it] }, page.texts.toList())
            assertEquals(expected.map { ids[it] }, page.nativeIndices.toList())
            if (offensive && !emoji) assertEquals(listOf(-700, 6001), page.nativeIndices.toList())
        }
    }
    @Test fun legacyDigitDismissalsAreRemovedWithoutClearingOtherDismissals() {
        val digits = "0123456789０１２３４５６７８９".map { it.toString() }
        val other = listOf("词条", "！", "😊", "1️⃣", "12", "①")
        val old = (digits + other).joinToString(HiddenCandidateRules.SEPARATOR.toString())
        assertEquals(other, HiddenCandidateRules.decode(old))
        assertEquals(HiddenCandidateRules.encode(other), HiddenCandidateRules.encode(digits + other))
        for (key in digits) assertEquals(other, HiddenCandidateRules.hide(other, key))
    }

    @Test fun emojiSwitchPreservesTextAndEngineIndices() {
        val raw = arrayOf("哈哈", "😄", "(≧▽≦)", "❤️", "👩🏽‍💻", "！", "好", "🙂你好")
        val ids = IntArray(raw.size) { it + 10 }
        val result = HiddenCandidateRules.visible(raw, ids, emptySet(), suggestEmoji = false)
        org.junit.Assert.assertArrayEquals(arrayOf("哈哈", "！", "好", "🙂你好"), result.texts)
        org.junit.Assert.assertArrayEquals(intArrayOf(10, 15, 16, 17), result.nativeIndices)
        org.junit.Assert.assertArrayEquals(raw, HiddenCandidateRules.visible(raw, ids, emptySet()).texts)
    }


    @Test
    fun decodeIgnoresEmptyEntries() {
        val raw = "你好${HiddenCandidateRules.SEPARATOR}${HiddenCandidateRules.SEPARATOR} 世界 "
        assertEquals(listOf("你好", "世界"), HiddenCandidateRules.decode(raw))
        assertEquals(emptyList<String>(), HiddenCandidateRules.decode(null))
        assertEquals(emptyList<String>(), HiddenCandidateRules.decode(""))
    }

    @Test
    fun decodeAndEncodeRoundTripWithoutDuplicates() {
        val encoded = HiddenCandidateRules.encode(listOf("比高", "比高", " 鼻高 ", ""))
        assertEquals(listOf("比高", "鼻高"), HiddenCandidateRules.decode(encoded))
    }

    @Test
    fun hideAppendsOnceAndIgnoresBlankWords() {
        val once = HiddenCandidateRules.hide(emptyList(), " 比高 ")
        assertEquals(listOf("比高"), once)
        assertEquals(once, HiddenCandidateRules.hide(once, "比高"))
        assertEquals(once, HiddenCandidateRules.hide(once, "   "))
    }

    @Test
    fun hideKeepsTheListBounded() {
        val full = (1..HiddenCandidateRules.LIMIT).map { "词$it" }
        val next = HiddenCandidateRules.hide(full, "新词")
        assertEquals(HiddenCandidateRules.LIMIT, next.size)
        assertTrue(next.contains("新词"))
        assertFalse(next.contains("词1"))
    }

    @Test
    fun restoreDropsOnlyTheRequestedWord() {
        val words = listOf("比高", "鼻高")
        assertEquals(listOf("鼻高"), HiddenCandidateRules.restore(words, "比高"))
        assertEquals(words, HiddenCandidateRules.restore(words, "没有这个词"))
    }

    @Test
    fun visibleKeepsEngineIndicesWhenWordsAreHidden() {
        val visible = HiddenCandidateRules.visible(
            arrayOf("比高", "鼻高", "比", ""),
            intArrayOf(4, 5, 6, 7),
            setOf("鼻高")
        )
        assertArrayEquals(arrayOf("比高", "比"), visible.texts)
        assertArrayEquals(intArrayOf(4, 6), visible.nativeIndices)
    }

    @Test
    fun visibleIdentityWhenNothingIsHidden() {
        val visible = HiddenCandidatesField.identity(arrayOf("a", "b"))
        assertArrayEquals(arrayOf("a", "b"), visible.texts)
        assertArrayEquals(intArrayOf(0, 1), visible.nativeIndices)
    }

    @Test(expected = IllegalArgumentException::class)
    fun visibleRejectsMisalignedInputs() {
        HiddenCandidateRules.visible(arrayOf("a", "b"), intArrayOf(0), emptySet())
    }

    /** Mirrors [HiddenCandidates.visible] without the preference backend. */
    private object HiddenCandidatesField {
        fun identity(candidates: Array<String>) = HiddenCandidateRules.visible(
            candidates,
            IntArray(candidates.size) { it },
            emptySet()
        )
    }
}
