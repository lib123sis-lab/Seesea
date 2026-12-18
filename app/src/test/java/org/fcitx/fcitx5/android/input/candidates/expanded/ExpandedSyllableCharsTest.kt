/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * m0333: a complete remainder syllable contributes its common single characters to the expanded
 * grid (ling -> 铃), after same-code words and before rare-character rows.
 */
class ExpandedSyllableCharsTest {
    @Test fun exactRemaindersKeepTheEntireReadingEvenWithNoNativeRows() {
        val table = File("src/main/assets/pinyin/syllable-chars.tsv").readLines()
            .filter { it.contains('\t') && !it.startsWith("#") }
            .associate { row -> row.substringBefore('\t') to row.substringAfter('\t').map { it.toString() }.distinct() }
        for (reading in listOf("qi", "shi", "yi", "ji", "ling", "zhi")) {
            val chars = ExpandedSyllableChars.charsForQuery(reading) { table.getValue(it) }
            assertEquals(table.getValue(reading), chars)
            val rows = ExpandedSyllableChars.merge(emptyList(), chars)
            assertEquals(chars, rows.map { it.text })
            assertEquals(chars.size, rows.map { it.index }.distinct().size)
            if (reading == "qi") assertTrue(rows.take(24).any { it.text == "欺" })
            val native = candidate(41, chars.last())
            val mixed = ExpandedSyllableChars.merge(listOf(native), chars)
            assertEquals(native, mixed.single { it.text == native.text })
            assertTrue(mixed.indexOf(native) <= 24)
            assertEquals(chars.size, mixed.size)
        }
    }


    private fun candidate(index: Int, text: String) = CandidateEntry(index, text)

    @Test
    fun trailingSyllableOfAWholeRunIsAccepted() {
        // The expanded grid passes the whole remainder, e.g. `tiaotiaoling`; the last syllable is
        // the only place single characters can come from.
        assertEquals(
            "5464",
            ExpandedSyllableChars.completeSyllable(
                "tiaotiaoling".takeLast(4),
                { reading -> reading == "ling" },
                { text -> NineKeyCandidateRules.encodeDigits(text) },
            ),
        )
        assertNull(
            ExpandedSyllableChars.completeSyllable(
                "tiaotiaoling",
                { reading -> reading == "ling" },
                { text -> NineKeyCandidateRules.encodeDigits(text) },
            ),
        )
    }

    @Test
    fun completeSyllableAcceptsAKnownReading() {
        val known = { reading: String -> reading == "ling" }
        assertEquals(
            "5464",
            ExpandedSyllableChars.completeSyllable("ling", known, { text -> NineKeyCandidateRules.encodeDigits(text) }),
        )
        assertEquals(
            "5464",
            ExpandedSyllableChars.completeSyllable(" LING ", known, { text -> NineKeyCandidateRules.encodeDigits(text) }),
        )
    }

    @Test
    fun completeSyllableRejectsPartialOrNonPinyin() {
        val known = { reading: String -> reading == "ling" }
        assertNull(ExpandedSyllableChars.completeSyllable("", known, { text -> NineKeyCandidateRules.encodeDigits(text) }))
        assertNull(ExpandedSyllableChars.completeSyllable("lin g", known, { text -> NineKeyCandidateRules.encodeDigits(text) }))
        assertNull(ExpandedSyllableChars.completeSyllable("n", known, { text -> NineKeyCandidateRules.encodeDigits(text) }))
        assertNull(ExpandedSyllableChars.completeSyllable("123", known, { text -> NineKeyCandidateRules.encodeDigits(text) }))
        assertNull(ExpandedSyllableChars.completeSyllable("lingx", known, { text -> NineKeyCandidateRules.encodeDigits(text) }))
    }

    @Test
    fun mergePutsCharactersAfterSameCodeWordsAndBeforeSingles() {
        val engine = listOf(candidate(0, "厘米"), candidate(1, "基米"), candidate(2, "哩"))
        val merged = ExpandedSyllableChars.merge(engine, listOf("领", "令", "铃"))
        assertEquals(listOf("厘米", "基米", "领", "令", "铃", "哩"), merged.map { it.text })
        assertEquals(
            listOf(0, 1, -107_000, -107_001, -107_002, 2),
            merged.map { it.index },
        )
    }

    @Test
    fun mergeSkipsCharactersAlreadyPresent() {
        val engine = listOf(candidate(0, "厘米"), candidate(1, "铃"))
        val merged = ExpandedSyllableChars.merge(engine, listOf("铃", "灵"))
        assertEquals(listOf("厘米", "灵", "铃"), merged.map { it.text })
        assertEquals(1, merged.count { it.text == "铃" })
    }

    @Test
    fun mergeKeepsCharactersOnTheFirstPageWhenEveryEngineRowIsAWord() {
        // `tiaotiaoling` is answered with whole-run words only: the old splice walked past all of
        // them, so `铃` landed beyond the first grid page and never showed up.
        val engine = (0 until 10).map { candidate(it, "条条" + ('另' + it)) }
        val merged = ExpandedSyllableChars.merge(engine, listOf("铃", "领", "令"))
        assertTrue(
            "铃 must be inside the first page (10 rows), was ${merged.take(10).map { it.text }}",
            merged.take(10).any { it.text == "铃" },
        )
        assertEquals(ExpandedSyllableChars.LEADING_SLOTS, merged.indexOfFirst { it.index < 0 })
    }

    @Test
    fun lingRowProvidesTheBellCharacter() {
        val file = File("src/main/assets/pinyin/syllable-chars.tsv")
        assumeTrue(file.isFile)
        val line = file.useLines { lines -> lines.firstOrNull { it.startsWith("ling\t") } }
        assumeTrue(line != null)
        val chars = line!!.substringAfter('\t').take(10)
        assertTrue("ling row must contain 铃, was $chars", chars.contains("铃"))
        val merged = ExpandedSyllableChars.merge(
            listOf(candidate(0, "厘米"), candidate(1, "基米")),
            chars.map { it.toString() },
        )
        assertTrue(merged.any { it.text == "铃" && it.index < 0 })
    }
}
