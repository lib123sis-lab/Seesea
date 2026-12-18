/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The 48 dp left column clips after roughly two syllables, so DP rows that differ only at the
 * tail (`bu zhi dan` / `bu zhi dao`) used to look like one label repeated three times.
 */
class NineKeySegmenterDedupeTest {

    private fun seg(vararg syllables: String) =
        NineKeySegmenter.Segmentation(syllables.toList(), 0.0)

    @Test
    fun distinctCollapsesSameSyllablesAndSamePreedit() {
        val input = listOf(
            seg("bu", "zhi", "dao"),
            seg("bu", "zhi", "dao"),
            seg("bu", "zhi", "dan"),
            seg("bu", "zhi", "dan"),
            seg("bu", "zi", "dan"),
        )
        assertEquals(
            listOf("bu zhi dao", "bu zhi dan", "bu zi dan"),
            NineKeySegmenter.distinct(input).map { it.preedit }
        )
    }

    @Test
    fun displayDedupeKeepsOneRowPerVisiblePrefix() {
        val input = listOf(
            seg("bu", "zhi", "dao"),
            seg("bu", "zhi", "dan"),
            seg("bu", "zhi", "dang"),
            seg("bu", "zi", "dan"),
        )
        assertEquals(
            listOf("bu zhi dao", "bu zi dan"),
            NineKeySegmenter.distinctForDisplay(input).map { it.preedit }
        )
    }

    @Test
    fun displayDedupeNeverDropsTheFirstRow() {
        val input = listOf(seg("ni"), seg("ni", "hao"))
        val displayed = NineKeySegmenter.distinctForDisplay(input, prefixSyllables = 1)
        assertEquals("ni", displayed.first().preedit)
        assertEquals(1, displayed.count { it.syllables.firstOrNull() == "ni" })
    }

    @Test
    fun abbreviationExpandsKnownInitialsToASyllableSplit() {
        val expanded = NineKeySegmenter.expandAbbreviation("hh")
        assertEquals(listOf("he", "he"), expanded?.syllables)
        assertEquals("he he", expanded?.preedit)
        // Unrelated initials are not abbreviations.
        org.junit.Assert.assertNull(NineKeySegmenter.expandAbbreviation("gg"))
    }

    @Test
    fun abbreviationBackedSplitMovesAheadOfFrequencyOrder() {
        val input = listOf(seg("ge", "ge"), seg("ge", "he"), seg("he", "he"))
        assertEquals(
            listOf("he he", "ge ge", "ge he"),
            NineKeySegmenter.preferAbbreviations(input).map { it.preedit }
        )
        // Without an abbreviation the input order is untouched.
        val plain = listOf(seg("ge", "ge"), seg("he", "ge"))
        assertEquals(plain, NineKeySegmenter.preferAbbreviations(plain))
    }

    @Test
    fun heheRunPrefersTheHeSplit() {
        val beams = NineKeySegmenter.segment("4343", loadSyllables())
        assertTrue("DP must explain hehe", beams.isNotEmpty())
        val ordered = NineKeySegmenter.preferAbbreviations(beams)
        assertEquals("he he", ordered.first().preedit)
    }

    @Test
    fun buzhidaoShowsOnlyOneBuZhiRow() {        val table = loadSyllables()
        val beams = NineKeySegmenter.segment("28944326", table)
        assertTrue("DP must explain buzhidao", beams.isNotEmpty())
        val displayed = NineKeySegmenter.distinctForDisplay(beams)
        assertTrue(displayed.isNotEmpty())
        assertTrue(displayed.first().preedit.startsWith("bu zhi"))
        assertEquals(
            "one visible bu zhi row only",
            1,
            displayed.count { it.preedit.startsWith("bu zhi") }
        )
    }

    private fun asset(path: String): File {
        val candidates = listOf(
            File("src/main/assets/$path"),
            File("app/src/main/assets/$path")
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
}
