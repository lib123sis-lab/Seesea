/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.pinyin.SyllableCharIndex
import org.junit.Assert.assertEquals
import org.junit.Test

class SingleSyllableRankOnceTest {
    @Test fun trimOrModelChangeDuringRankingCannotRepopulateTheOldOrder() {
        for (prefix in listOf(false, true)) {
            val index = SyllableCharIndex(mapOf("ji" to listOf("记", "几")))
            fun read(weight: (String) -> Float) = if (prefix) index.prefixChars("j", 1, weight)
                else index.chars("ji", 1, weight)
            val old = read { word ->
                if (word == "记") {
                    index.clearCache()
                    assertEquals(listOf("几"), read { if (it == "几") 2f else 1f })
                }
                0f
            }
            assertEquals(listOf("记"), old)
            assertEquals(listOf("几"), read { error("new order should still be cached") })
        }
    }

    @Test fun bundledInitialsAndExactRowsHaveTheSameWinnersAsFullStableSorting() {
        val table = java.io.File("src/main/assets/pinyin/syllable-chars.tsv")
            .useLines { SyllableCharIndex.parseTable(it) }
        val index = SyllableCharIndex(table)
        fun score(word: String) = (word.hashCode() % 101).toFloat()
        check(table.getValue("ji").size > 300)
        for (letter in 'a'..'z') {
            val key = letter.toString()
            val row = table.filterKeys { it.startsWith(key) }.values.flatten().distinct()
            val expected = row.sortedByDescending(::score).take(6)
            assertEquals(key, expected, index.prefixChars(key, 6, ::score))
        }
        for ((key, row) in table) {
            val expected = row.sortedByDescending(::score).take(24)
            assertEquals(key, expected, index.chars(key, 24, ::score))
        }
    }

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

    @Test fun largeInitialPoolsKeepTheBestLateMatchesWithoutReorderingTies() {
        val pool = (0 until 2545).map { it.toString() }
        val index = SyllableCharIndex(mapOf("ji" to pool.take(1400), "jia" to pool.drop(1200), "yi" to listOf("一")))
        var calls = 0
        fun weight(word: String) = (word.toInt() % 577).toFloat()
        val expected = pool.sortedByDescending(::weight).take(6)
        assertEquals(expected, index.prefixChars("j", 6) { calls++; weight(it) })
        assertEquals(pool.size, calls)
        assertEquals(expected, index.prefixChars("j", 6) { error("cache miss") })
    }

    @Test fun emptyAndSingleElementAvoidScorer() {
        var calls = 0
        val scorer: (String) -> Float = { calls++; 0f }
        assertEquals(emptyList<String>(), SyllableCharIndex.rankOnce(emptySet(), 10, scorer))
        assertEquals(listOf("甲"), SyllableCharIndex.rankOnce(setOf("甲"), 10, scorer))
        assertEquals(0, calls)
    }
}
