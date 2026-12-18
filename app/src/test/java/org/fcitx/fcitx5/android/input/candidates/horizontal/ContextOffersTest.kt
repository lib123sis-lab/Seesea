// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class ContextOffersTest {
    @Test fun punctuationRequiresAnUnseparatedPhrase() {
        for ((phrase, symbol) in mapOf("How are you" to "?", "Thank you" to "!", "Hello" to ",")) {
            val context = requireNotNull(ContextOffers.predictionContext(phrase))
            assertTrue(symbol in ContextOffers.next(context, emptyList()))
            assertEquals(symbol, ContextOffers.insertion(phrase, symbol))
            val spaced = requireNotNull(ContextOffers.predictionContext("$phrase "))
            assertFalse(symbol in ContextOffers.next(spaced, listOf(symbol)))
            assertNull(ContextOffers.insertion("$phrase ", symbol))
        }
        assertEquals("today", ContextOffers.next("how are you ", emptyList()).first())
        assertEquals(" for", ContextOffers.insertion("Thank you", "for"))
        assertEquals("for", ContextOffers.insertion("Thank you ", "for"))
    }

    @Test fun noStrayPunctuationOrSensitiveFragments() {
        for (pronoun in listOf("I", "you", "it", "they", "we", "he", "she")) {
            assertTrue(ContextOffers.next(pronoun, listOf("?", "!")).all { it.first().isLetter() })
            assertNull(ContextOffers.insertion(pronoun, "?"))
        }
        for (text in listOf(null, "a@hello", "https://hello", "Hello\n", "Hello!")) {
            assertNull(ContextOffers.insertion(text, "!"))
            assertNull(ContextOffers.insertion(text, "there"))
        }
        assertEquals(listOf("today"), ContextOffers.next("later", listOf("!", "today", ",")))
    }

    @Test fun conversationalAndWorkPhrasesKeepTheWordBoundary() {
        for ((sentence, first) in mapOf(
            "I don’t" to "know", "Let’s" to "go", "Please find" to "attached",
            "pull" to "request", "source" to "code", "New" to "York"
        )) {
            val context = requireNotNull(ContextOffers.predictionContext(sentence))
            assertEquals(first, ContextOffers.next(context, emptyList()).first())
            assertEquals(" $first", ContextOffers.insertion(sentence, first))
            assertEquals(first, ContextOffers.insertion("$sentence ", first))
        }
    }

    @Test fun mixedBoundariesAndApostrophes() {
        assertEquals("can't wait", ContextOffers.phrase("他说I can’t wait"))
        assertEquals("to", ContextOffers.next("can't wait", emptyList()).first())
        assertEquals(" I’m", ContextOffers.insertion("他说hello", "I’m"))
        assertEquals("I’m", ContextOffers.insertion("hello ", "I’m"))
        assertNull(ContextOffers.insertion("hello", "can''t"))
        assertNull(ContextOffers.predictionContext("https://地址/例hello"))
        assertNull(ContextOffers.predictionContext("a@中文hello"))
    }

    @Test fun contextualOffers() {
        assertEquals("how are",ContextOffers.phrase("Hello how are "))
        assertNull(ContextOffers.phrase("person@domain.com"))
        assertEquals("you",ContextOffers.next("how are", listOf("we")).first())
        assertEquals("1 m",ContextOffers.convert("100cm"))
        assertEquals("90 min",ContextOffers.convert("1.5h"))
        assertEquals("1 GiB",ContextOffers.convert("1024MiB"))
        assertNull(ContextOffers.convert("2H"))
        assertNull(ContextOffers.convert("123"))
        val clock = java.util.GregorianCalendar(2026,11,31)
        assertEquals("1月1日",ContextOffers.date("mingtian") { clock })
        assertEquals("2026-12-31",ContextOffers.date("riqi") { clock })
    }
}
