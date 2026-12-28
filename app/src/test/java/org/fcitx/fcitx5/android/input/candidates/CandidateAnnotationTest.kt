// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateAnnotationTest {
    @Test fun alignWithTheDisplayedGlyphAfterSymbolsAndSurrogates() {
        val word = "A你🙂𬉼好!"
        val result = CandidateAnnotation.align(word, listOf("", "nǐ", "", "ǒu", "hǎo", ""), 2)
        assertEquals(listOf("你", "𬉼", "好"), result.map { ("1." + word).substring(it.start, it.end) })
        assertEquals(listOf("nǐ", "ǒu", "hǎo"), result.map { it.syllable })
    }

    @Test fun incompleteAlignmentNeverShiftsAnnotationsToAnotherCharacter() {
        assertTrue(CandidateAnnotation.align("你和我", listOf("nǐ", "wǒ")).isEmpty())
        assertTrue(CandidateAnnotation.align("你", listOf("nǐ", "hǎo")).isEmpty())
        assertTrue(CandidateAnnotation.align("OK👌", listOf("", "", "")).isEmpty())
    }
}
