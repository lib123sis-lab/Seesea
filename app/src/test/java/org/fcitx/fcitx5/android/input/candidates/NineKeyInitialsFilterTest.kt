package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyInitialsFilterTest {

    @Test
    fun blankOrTooLongTokensMeanNoFilter() {
        assertEquals("", NineKeyInitialsFilter.apply("42622", ""))
        assertEquals("", NineKeyInitialsFilter.apply("", "g"))
        assertEquals("", NineKeyInitialsFilter.apply("42", "ganba"))
    }

    @Test
    fun normalizesCaseAndSeparators() {
        assertEquals("ganba", NineKeyInitialsFilter.apply("42622", "GAN BA"))
        assertEquals("hb", NineKeyInitialsFilter.apply("42622", "h-b"))
        assertEquals("gb", NineKeyInitialsFilter.apply("42622", "g'b"))
    }

    @Test
    fun rejectsLettersTheDigitCannotProduce() {
        // '4' carries ghi, not z.
        assertEquals("", NineKeyInitialsFilter.apply("42622", "zgan"))
        // '2' carries abc, not h.
        assertEquals("", NineKeyInitialsFilter.apply("42622", "gh"))
    }

    @Test
    fun rejectsNonLetterTokens() {
        assertEquals("", NineKeyInitialsFilter.apply("42", "g1"))
        assertEquals("", NineKeyInitialsFilter.apply("42", "g."))
    }

    @Test
    fun matchesCompactReadingPrefix() {
        assertTrue(NineKeyInitialsFilter.matches("gan'ba", "ganba"))
        assertTrue(NineKeyInitialsFilter.matches("gan ba", "ganba"))
        assertTrue(NineKeyInitialsFilter.matches("hao'ba", "ha"))
        assertFalse(NineKeyInitialsFilter.matches("hao'ba", "ganba"))
    }

    @Test
    fun matchesWordInitials() {
        assertTrue(NineKeyInitialsFilter.matches("hao'ba", "hb"))
        assertTrue(NineKeyInitialsFilter.matches("gan'ba", "gb"))
        assertFalse(NineKeyInitialsFilter.matches("hao'ba", "gb"))
    }

    @Test
    fun distinguishesSplitsWithTheSameInitials() {
        // gan ba and gao ba both start with gb, so only the reading can tell them apart.
        assertTrue(NineKeyInitialsFilter.matches("gan'ba", "ganba"))
        assertFalse(NineKeyInitialsFilter.matches("gao'ba", "ganba"))
        assertTrue(NineKeyInitialsFilter.matches("gao'ba", "gaoba"))
        assertFalse(NineKeyInitialsFilter.matches("gan'ba", "gaoba"))
    }

    @Test
    fun blankFilterMatchesEverythingButABlankReadingDoesNot() {
        assertTrue(NineKeyInitialsFilter.matches(null, ""))
        assertTrue(NineKeyInitialsFilter.matches("", ""))
        assertFalse(NineKeyInitialsFilter.matches(null, "hb"))
        assertFalse(NineKeyInitialsFilter.matches("", "hb"))
    }

    @Test
    fun readingWithoutSyllableSeparatorsMatchesItsOwnPrefixOnly() {
        // Without separators the syllable structure is unknown, so only a compact prefix can match.
        assertFalse(NineKeyInitialsFilter.matches("haoba", "hb"))
        assertTrue(NineKeyInitialsFilter.matches("haoba", "haoba"))
        assertTrue(NineKeyInitialsFilter.matches("haoba", "hao"))
    }
}
