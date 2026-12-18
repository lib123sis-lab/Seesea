/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The digit code for `zhi`/`chi`/`shi` is one digit longer than the code for `zi`/`ci`/`si`
 * (the `h` lives on the same key as `g/h/i`), so the two spellings can never share a table
 * lookup key. They can, however, share the *digit run* the user typed: `94` is both `zi` and the
 * bare initials of `zhi`. NinKeySegmenter therefore adds penalised fuzzy readings while it
 * beams, and this test pins that both spellings surface in the very first segmentation group —
 * which is what the left column and the candidate lookup consume.
 */
class NineKeySegmenterFuzzyTest {

    private fun table(): NineKeySyllables = NineKeySyllables(
        mapOf(
            "94" to listOf(NineKeySyllables.Entry("zi", "94", 100_000)),
            "944" to listOf(NineKeySyllables.Entry("zhi", "944", 100_000)),
            "74" to listOf(NineKeySyllables.Entry("si", "74", 100_000)),
            "744" to listOf(NineKeySyllables.Entry("shi", "744", 100_000))
        )
    )

    @Test
    fun ziAndZhiShareTheSameDigitRun() {
        val spellings = NineKeySegmenter.segment("94", table()).map { it.preedit }
        assertTrue("expected zi in $spellings", spellings.contains("zi"))
        assertTrue("expected zhi in $spellings", spellings.contains("zhi"))
    }

    @Test
    fun siAndShiShareTheSameDigitRun() {
        val spellings = NineKeySegmenter.segment("74", table()).map { it.preedit }
        assertTrue("expected si in $spellings", spellings.contains("si"))
        assertTrue("expected shi in $spellings", spellings.contains("shi"))
    }

    @Test
    fun existingSpellingKeepsMoreThanItsFuzzyPartner() {
        val best = NineKeySegmenter.segment("944", table()).first().preedit
        assertTrue("expected zhi to rank first, got $best", best == "zhi")
    }
}
