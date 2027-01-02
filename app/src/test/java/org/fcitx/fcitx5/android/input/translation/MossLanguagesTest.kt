// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.junit.Assert.*
import org.junit.Test

class MossLanguagesTest {
    @Test fun everyModelLanguageCanBeSelected() {
        val expected = "zh en es fr de ja it ko ru ar fa he pl pt cs da sv hu el tr".split(' ').toSet()
        assertEquals(expected, MossLanguages.supported)
        assertTrue(HyPrompt.languages.containsAll(expected))
        assertEquals(HyPrompt.languages.size, HyPrompt.shortNames.size)
        assertEquals("zh", MossLanguages.language("zh-Hant"))
        assertEquals("he", MossLanguages.language("iw-IL"))
        assertEquals("pt", MossLanguages.language("pt-BR"))
        assertNull(MossLanguages.language("th-TH"))
        assertNull(MossLanguages.language("yue"))
    }

    @Test fun shortTextHasABoundedGenerationBudget() {
        assertTrue(MossLanguages.frameLimit("Hola.") in 25..40)
        assertTrue(MossLanguages.frameLimit("1234") > MossLanguages.frameLimit("abcd"))
        assertTrue(MossLanguages.frameLimit("漢字") > MossLanguages.frameLimit("ab"))
        assertEquals(180, MossLanguages.frameLimit("x".repeat(500)))
    }

    @Test fun longUtteranceIsNeverTruncatedOrSplitInsideAnEmoji() {
        for (language in MossLanguages.supported) {
            val text = "看".repeat(31) + "🌷".repeat(100) + " end"
            var start = 0
            while (start < text.length) {
                val end = MossLanguages.end(text, start, language)
                assertTrue(end > start && end <= text.length)
                assertFalse(text[end - 1].isHighSurrogate())
                start = end
            }
        }
    }
}
