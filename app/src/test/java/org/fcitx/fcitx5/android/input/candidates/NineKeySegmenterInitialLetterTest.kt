/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * G77: mixed-shot initials must be reproducible.
 *
 * `initialLetters` used to walk `table.codes()` (a `HashMap`-backed set) and keep the first code
 * seen per digit, so `7` could name `s` or `r` depending on iteration order. The same digit run
 * then previewed differently across restarts. The fix picks the highest-frequency entry across
 * all codes of a digit, ties broken lexicographically.
 */
class NineKeySegmenterInitialLetterTest {

    private fun entry(syllable: String, code: String, frequency: Int) =
        NineKeySyllables.Entry(syllable, code, frequency)

    private fun lettersFor(vararg entries: NineKeySyllables.Entry): String {
        val table = NineKeySyllables.forTests(entries.toList())
        // `7` has no one-digit code here, so the mixed split has to name the bare initial.
        val mixed = NineKeySegmenter.segmentMixed("7", table)
        assertNotNull("mixed split must cover 7", mixed)
        return mixed!!.first().syllables.joinToString("")
    }

    @Test
    fun highestFrequencyReadingNamesTheInitial() {
        assertEquals("r", lettersFor(entry("shi", "744", 100), entry("ri", "74", 200)))
        assertEquals("s", lettersFor(entry("shi", "744", 300), entry("ri", "74", 100)))
    }

    @Test
    fun tiesAreBrokenLexicographicallyNotByHashOrder() {
        val forward = lettersFor(entry("shi", "744", 100), entry("ri", "74", 100))
        val reversed = lettersFor(entry("ri", "74", 100), entry("shi", "744", 100))
        assertEquals("ri sorts before shi", "r", forward)
        assertEquals(forward, reversed)
    }
}
