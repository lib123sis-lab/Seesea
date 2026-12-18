/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class SingleSyllableRankOnceTest {
    @Test fun stableOrderAndAtMostOneScorePerCharacter() {
        val chars = linkedSetOf("甲", "乙", "丙", "丁", "戊", "己", "庚", "辛")
        val weights = listOf(0f, -0f, -7f, -7f, Float.NaN, Float.POSITIVE_INFINITY, 0f, Float.NEGATIVE_INFINITY)
        val score = chars.zip(weights).toMap()
        for (limit in listOf(1, 3, 8, 20)) {
            val expected = chars.sortedByDescending { score.getValue(it) }.take(limit)
            val calls = mutableMapOf<String, Int>()
            val actual = SyllableCharIndex.rankOnce(chars, limit) { word ->
                calls[word] = (calls[word] ?: 0) + 1
                score.getValue(word)
            }
            assertEquals(expected, actual)
            assertEquals(chars.associateWith { 1 }, calls)
        }
    }

    @Test fun emptyAndSingleElementAvoidScorer() {
        var calls = 0
        val scorer: (String) -> Float = { calls++; 0f }
        assertEquals(emptyList<String>(), SyllableCharIndex.rankOnce(emptySet(), 10, scorer))
        assertEquals(listOf("甲"), SyllableCharIndex.rankOnce(setOf("甲"), 10, scorer))
        assertEquals(0, calls)
    }
}
