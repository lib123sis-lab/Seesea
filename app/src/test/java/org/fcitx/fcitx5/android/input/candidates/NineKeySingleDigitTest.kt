/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySingleDigitTest {

    private fun syllables() = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("a", "2", 10),
            NineKeySyllables.Entry("ba", "22", 8),
            NineKeySyllables.Entry("ca", "22", 5),
        )
    )

    private fun characters() = NineKeyCharacters.forTests(
        mapOf(
            "2" to listOf("阿", "啊"),
            "22" to listOf("八", "吧"),
        )
    )

    @Test
    fun defaultsToAllLettersOnTheKey() {
        val result = NineKeySingleDigit.candidates('2', null, syllables(), characters())
        // The one-letter syllable a is pinned first: 2 must always be able to produce 阿/啊.
        assertEquals(listOf("阿", "啊", "八", "吧"), result)
    }

    @Test
    fun selectedLetterFiltersCandidates() {
        val result = NineKeySingleDigit.candidates('2', 'b', syllables(), characters())
        assertEquals(listOf("八", "吧"), result)
        assertTrue(result.none { it == "阿" })
    }

    @Test
    fun unknownDigitHasNoCandidates() {
        assertTrue(NineKeySingleDigit.candidates('1', 'a', syllables(), characters()).isEmpty())
    }

    @Test
    fun aIsAlwaysOfferedForDigitTwo() {
        val result = NineKeySingleDigit.candidates('2', null, syllables(), characters())
        assertTrue("single digit 2 must offer 啊", "啊" in result)
        assertEquals(listOf("阿", "啊"), result.take(2))
    }

    @Test
    fun selectingTheOneLetterSyllableKeepsItsCharactersFirst() {
        val result = NineKeySingleDigit.candidates('2', 'a', syllables(), characters())
        assertEquals(listOf("阿", "啊"), result.take(2))
    }

    @Test
    fun shippedTablesOfferAForDigitTwo() {
        val syllables = loadSyllables()
        val characters = loadCharacters()
        val result = NineKeySingleDigit.candidates('2', null, syllables, characters)
        assertTrue("shipped tables must offer 啊 on 2", "啊" in result)
        assertTrue(result.indexOf("啊") < 4)
    }

    @Test
    fun rareCharactersDoNotCrowdTheFirstScreen() {
        val result = NineKeySingleDigit.candidates('2', null, loadSyllables(), loadCharacters())
        // #4: only 阿/啊 are pinned; 锕/嗄/錒 stay in the frequency tail instead of the first page.
        assertEquals(listOf("阿", "啊"), result.take(2))
        assertTrue(listOf("锕", "嗄", "錒").none { it in result.take(8) })
    }

    @Test
    fun shippedTablesOfferEForDigitThree() {
        val result = NineKeySingleDigit.candidates('3', null, loadSyllables(), loadCharacters())
        // e is a one-letter syllable on key 3; 额/饿 are pinned ahead of the crowded tail.
        assertEquals(listOf("额", "饿"), result.take(2))
    }

    @Test fun coldStripPreservesShippedLeadersAndDigitMembership() {
        val syllables = loadSyllables()
        val chars = loadCharacters()
        for (key in '2'..'9') {
            val cold = NineKeySingleDigit.firstFrame(key, null)
            assertEquals(NineKeySingleDigit.candidates(key, null, syllables, chars).take(2), cold.take(2))
            assertEquals(cold.distinct(), cold)
            assertTrue(cold.size >= 6)
            val valid = syllables.codes().filter { it.startsWith(key) }.flatMap { chars.entries(it) }.toSet()
            assertTrue("unexpected words for $key: ${cold - valid}", valid.containsAll(cold))
        }
        for (key in "01x") assertTrue(NineKeySingleDigit.firstFrame(key, null).isEmpty())
    }

    @Test fun warmRowsMatchLiveResultsAndNeverOverrideALetterOrReplacementTable() {
        val source = loadSyllables()
        val chars = loadCharacters()
        chars.warmRows(source)
        for (digit in '2'..'9') {
            assertEquals(NineKeySingleDigit.candidates(digit, null, source, chars),
                chars.initialRow(digit, null, source))
            for (letter in NineKeySingleDigit.lettersFor(digit)) {
                assertEquals(NineKeySingleDigit.candidates(digit, letter, source, chars),
                    chars.initialRow(digit, letter, source))
            }
        }
        assertTrue(chars.initialRow('9', 'w', source) === chars.initialRow('9', 'w', source))
        assertEquals(chars.initialRow('9', null, source), chars.initialRow('9', 'b', source))
        val other = syllables()
        assertTrue(chars.initialRow('9', null, other).isEmpty())
        chars.warmRows(other)
        assertTrue(chars.initialRow('9', null, other).isEmpty())
    }

    private fun asset(path: String): java.io.File {
        val candidates = listOf(
            java.io.File("src/main/assets/$path"),
            java.io.File("app/src/main/assets/$path")
        )
        return candidates.firstOrNull { it.exists() } ?: error("asset not found: $path")
    }

    private fun loadSyllables(): NineKeySyllables {
        val entries = ArrayList<NineKeySyllables.Entry>()
        asset("ninekey/t9-syllables.tsv").useLines { lines ->
            lines.forEach { line ->
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val parts = line.split('\t')
                if (parts.size < 2) return@forEach
                val syllable = parts[0].trim()
                val code = parts[1].trim()
                if (syllable.isEmpty() || code.isEmpty()) return@forEach
                entries += NineKeySyllables.Entry(
                    syllable,
                    code,
                    parts.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                )
            }
        }
        return NineKeySyllables.forTests(entries)
    }

    private fun loadCharacters(): NineKeyCharacters {
        val map = HashMap<String, MutableList<String>>()
        asset("ninekey/t9-chars.tsv").useLines { lines ->
            lines.forEach { line ->
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val parts = line.split('\t')
                if (parts.size < 2) return@forEach
                val code = parts[0].trim()
                val char = parts[1].trim()
                if (code.isEmpty() || char.isEmpty()) return@forEach
                map.getOrPut(code) { ArrayList() }.add(char)
            }
        }
        return NineKeyCharacters.forTests(map)
    }
}
