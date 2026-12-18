/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G77/G80: the preview strip must read the same split the candidates were built from.
 *
 * The reported `zheszhenkuaile` came from the native engine spelling `shi` as `s` (one letter per
 * key). These tests pin the Kotlin side of the contract: a full-syllable directory wins, a
 * shorthand/mixed split is never painted as syllables, and the fallback degrades to the initials
 * the user actually pressed instead of inventing a syllable.
 */
class NineKeyPreviewTextTest {
    @Test fun uniqueLongSpellingPrecedesIncidentalSplitUnlessUserSelected() {
        fun resolve(locked: Boolean) = NineKeyPreviewText.fullSyllable("74364", "sheng", locked) ?: "she mi"
        assertEquals("sheng", NineKeyPreviewText.choose("74364", "she mi", null, null, null, resolve(false)))
        assertEquals("she mi", resolve(true))
        assertNull(NineKeyPreviewText.fullSyllable("64426", null, false))
        assertNull(NineKeyPreviewText.fullSyllable("426", "gan", false))
        assertNull(NineKeyPreviewText.fullSyllable("96348", "sheng", false))
    }


    private fun choose(
        digits: String,
        directory: String? = null,
        incomplete: String? = null,
        single: String? = null,
        initials: String? = null,
    ) = NineKeyPreviewText.choose(digits, directory, incomplete, single, initials)

    @Test
    fun fullSyllableDirectoryWins() {
        assertEquals(
            "zhe shi zhen kuai le",
            choose("9437449436582453", directory = "zhe shi zhen kuai le", initials = "zszkl")
        )
    }

    @Test
    fun firstCandidateReadingMustCoverTheExactDigits() {
        assertEquals("xi an", NineKeyPreviewText.choose("9426", "xiao", null, null, null, "xi an"))
        assertEquals("gu ao", NineKeyPreviewText.choose("4826", "huan", null, null, null, "gu ao"))
        assertEquals("ju e", NineKeyPreviewText.choose("583", "jue", null, null, null, "ju e"))
        assertEquals("huan", NineKeyPreviewText.choose("4826", "huan", null, null, null, "hu an chen"))
        assertEquals("huan", NineKeyPreviewText.choose("4826", "huan", null, null, null, "h uan"))
    }

    @Test
    fun explicitSelectionKeepsItsSyllableBoundaries() {
        assertTrue(NineKeyInitialsFilter.matchesSegmentation("huan'le", listOf("huan")))
        assertTrue(NineKeyInitialsFilter.matchesSegmentation("xi'an", listOf("xi", "an")))
        assertFalse(NineKeyInitialsFilter.matchesSegmentation("hu'an", listOf("huan")))
        assertFalse(NineKeyInitialsFilter.matchesSegmentation("xi'an", listOf("xian")))
    }

    @Test
    fun anExactDictionarySplitCanBePresentedAsASelectableRow() {
        val split = NineKeyPreviewText.exactSegmentation("9426", "xi an")
        assertEquals(listOf("xi", "an"), split?.syllables)
        assertEquals("ju e", NineKeyPreviewText.exactSegmentation("583", "ju e")?.preedit)
        assertEquals("ju e", choose("583", directory = "ju e", initials = "jtd"))
        assertNull(NineKeyPreviewText.exactSegmentation("9426", "xiao ai"))
    }

    @Test
    fun explicitSingleSyllableRequiresKnownReadingAndKeepsPolyphones() {
        val huan = setOf("环", "还", "换")
        assertFalse(NineKeyExactReading.matchesCharacter("官", "huan", huan, null))
        assertTrue(NineKeyExactReading.matchesCharacter("还", "huan", huan, "hai"))
        assertFalse(NineKeyExactReading.matchesCharacter("官", "huan", null, null))
        assertTrue(NineKeyExactReading.matchesCharacter("换", "huan", null, "huan"))
    }

    @Test
    fun mixedShorthandIsNeverPaintedAsSyllables() {
        // `s` here is the engine's one-letter spelling of `shi`, not a syllable.
        assertEquals(
            "zszkl",
            choose("9437449436582453", directory = "s zhen kuai le", initials = "zszkl")
        )
    }

    @Test
    fun singleLetterSyllablesAreRejectedButTrailingPartialIsKept() {
        assertFalse(NineKeyPreviewText.isSyllableDirectory("a m"))
        assertFalse(NineKeyPreviewText.isSyllableDirectory("s zhen kuai le"))
        assertTrue(NineKeyPreviewText.isSyllableDirectory("zhe shi"))

        // `ke bu ke y`: `yu` is only halfway typed, so the trailing single letter is honest.
        assertEquals(
            "ke bu ke y",
            choose("53258253", incomplete = "ke bu ke y", initials = "kbky")
        )
        // A shorthand split is not a partial full-pinyin prefix.
        assertEquals(
            "kbky",
            choose("53258253", incomplete = "s zhen kuai", initials = "kbky")
        )
    }

    @Test
    fun singleKeyUsesTheKeyLetterAndItsFallback() {
        assertEquals("m", choose("6", single = "m", initials = "m"))
        assertEquals("m", choose("6", single = null, initials = "m"))
        assertNull(choose("6"))
    }

    @Test
    fun emptyRunHasNoPreviewAndNoSourceMeansNoPreview() {
        assertNull(choose(""))
        assertNull(choose("9437"))
    }

    @Test
    fun everyAcceptedPreviewIsReadable() {
        // Property: for every multi-digit run, either the result is a full-syllable directory or
        // it contains no space-separated one-letter segment (compact initials have no spaces).
        val cases = listOf(
            Triple("9437449436582453", "zhe shi zhen kuai le", "zszkl"),
            Triple("744", "s", "s"),
            Triple("64", "ni", "n"),
            Triple("5824", "kuai", "k"),
        )
        for ((digits, directory, initials) in cases) {
            val preview = choose(digits, directory = directory, initials = initials)
            if (preview != null && preview.contains(' ')) {
                assertTrue(
                    "preview '$preview' must be full syllables",
                    NineKeyPreviewText.isSyllableDirectory(preview)
                )
            }
        }
    }

    @Test
    fun realTableSplitsTheReportedRunIntoFullSyllables() {
        val table = loadSyllables()
        // 这(943) 是(744) 真(9436) 快(5824) 乐(53)
        val digits = "9437449436582453"
        val segmentations = NineKeySegmenter.segment(digits, table)
        assertTrue("DP must split the reported run, got $segmentations", segmentations.isNotEmpty())
        val directory = segmentations.first().preedit
        assertTrue(
            "winning split must not contain one-letter segments: $directory",
            NineKeyPreviewText.isSyllableDirectory(directory)
        )
        val initials = NineKeyShorthand.initials(digits, table).replace(" ", "")
        val preview = choose(digits, directory = directory, initials = initials)
        assertEquals(directory, preview)
        assertTrue(
            "the reported `s` for `shi` must not survive: $preview",
            preview!!.split(' ').contains("shi")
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
