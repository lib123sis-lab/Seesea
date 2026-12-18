// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.horizontal.ContextOffers
import org.fcitx.fcitx5.android.input.candidates.horizontal.EnglishContractions
import org.junit.Assert.*
import org.junit.Test

class EnglishPhraseTest {
    @Test fun nextWordsFromTheMostRecentPhrase() {
        val pairs = mapOf("how are" to "you", "thank you" to "for", "I would" to "like",
            "I am" to "going", "nice to" to "meet", "see you" to "soon", "let me" to "know",
            "could you" to "please", "I’d" to "like", "we’re" to "going")
        for ((phrase, first) in pairs) {
            val tail = requireNotNull(ContextOffers.phrase("First line\n" + phrase.replace(" ", "  ") + " "))
            assertEquals(phrase, first, ContextOffers.next(tail, listOf("sample")).first())
        }
        for (raw in listOf("a@host.com", "https://example.com/test", "abc_def", "it's!", "'''", "foo/bar"))
            assertNull(raw, ContextOffers.phrase(raw))
        assertEquals(listOf("today", "tomorrow"),
            ContextOffers.next("later", listOf("today", "Today", "3.14", "tomorrow")))
    }

    @Test fun namesRemainOptionalAndUseTheWholeComposition() {
        val names = listOf("iPhone", "iPad", "GitHub", "ChatGPT", "OpenAI", "Android",
            "Windows", "Wi-Fi", "macOS", "YouTube", "Seesea", "USB-C")
        for (name in names) {
            val raw = name.lowercase().replace("-", "")
            assertEquals(name, EnglishNames.canonical(raw))
            assertEquals(listOf(name, raw), LatinCandidates.extract(raw, emptySet()) { null })
            assertEquals(listOf(name), LatinCandidates.extract(name, emptySet()) { null })
            assertNull(EnglishNames.canonical("nihao" + raw))
        }
        assertTrue(LatinCandidates.extract("nihao", setOf("ni", "hao")) { null }.isEmpty())
    }

    @Test fun contractionsNeverReplaceTheirLiteralSpelling() {
        val pairs = mapOf("its" to "it's", "were" to "we're", "well" to "we'll",
            "id" to "I'd", "theyd" to "they'd", "youre" to "you're")
        for ((raw, extra) in pairs) {
            assertEquals(listOf(extra), EnglishContractions.offers(raw))
            assertEquals(raw, EnglishHabit.apply(raw, "say ", EnglishHabit.CAP_SENTENCES))
        }
    }

    @Test fun separateCommitsDoNotBreakAddressesTimesOrAbbreviations() {
        fun apply(text: String, before: String = "") = EnglishHabit.apply(text, before, EnglishHabit.CAP_SENTENCES)
        assertEquals("example.org", apply("example.org"))
        assertEquals("example.org/path", apply("example.org/path"))
        assertEquals("12:", apply("12:"))
        assertEquals("1,", apply("1,"))
        assertEquals(".", apply(".", "e"))
        assertEquals("g", apply("g", "e."))
        assertEquals(". ", apply(".", "e.g"))
        assertEquals("team", apply("team", "U.S. "))
        assertEquals("Hello Bob! ", apply("hello Bob!"))
        assertEquals("iPhone", apply("iPhone"))
        assertEquals("macOS", apply("macOS"))
    }
}
