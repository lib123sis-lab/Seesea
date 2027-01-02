// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class InitialCandidateStripTest {
    @Test fun coldPreviewSharesTheNormalFirstThreeChoicesAndOwnsEachTicket() {
        for (letter in 'a'..'z') {
            val code = letter.toString()
            val words = InitialCandidateStrip.preview(letter)
            if (letter in "iuv") {
                assertTrue(words.isEmpty())
                continue
            }
            val normal = InitialCandidateStrip.fill(letter, emptyArray(), intArrayOf(), -500) { false }
            assertEquals(normal.first.take(3), words)
            val page = PendingWordPage(code, words, 4L)
            for (i in words.indices) {
                assertTrue(page.accepts(page.indices[i], words[i], code, words, words.toTypedArray(), page.indices))
                assertFalse(page.accepts(page.indices[i], words[i], code + "i", words, words.toTypedArray(), page.indices))
            }
        }
        assertEquals(listOf("就", "家", "见"), InitialCandidateStrip.preview('j'))
    }

    @Test fun singleLetterPreservesNativeIdsAndHiddenWords() {
        val (texts, ids) = InitialCandidateStrip.fill('b', arrayOf("🙅‍♀️", "不", "不", "b"), intArrayOf(0, 1, 9, 3), -500) { it == "吧" }
        assertEquals("不", texts.first())
        assertEquals(1, ids.first())
        assertEquals(3, ids.last())
        assertFalse("吧" in texts)
        assertEquals(texts.size, texts.distinct().size)
        assertTrue(texts.size >= 6)
    }

    @Test fun onlyTheExplicitAffirmativeShortcutSurvivesInitialFiltering() {
        assertEquals("👌", EmojiSuggestions.forInput("hao", null))
        assertEquals("👌", EmojiSuggestions.forInput("h", null))
        assertNull(EmojiSuggestions.forInput("h", "4"))
        assertNull(EmojiSuggestions.forInput("h!", null))
        val native = arrayOf("好", "👌", "🙅‍♀️", "还")
        val tickets = intArrayOf(0, -99999, 1, 2)
        val (words, ids) = InitialCandidateStrip.fill('h', native, tickets, -500) { false }
        assertEquals("好", words.first())
        assertEquals(-99999, ids[words.indexOf("👌")])
        assertFalse("🙅‍♀️" in words)
        assertFalse("👌" in InitialCandidateStrip.fill('h', native, tickets, -500) { it == "👌" }.first)
        assertFalse("👌" in InitialCandidateStrip.fill('m', native, tickets, -500) { false }.first)
    }

    @Test fun everyPinyinInitialHasColdStartChoices() {
        for (letter in 'a'..'z') {
            val (texts, ids) = InitialCandidateStrip.fill(letter, emptyArray(), intArrayOf(), -500) { false }
            if (letter in "iuv") {
                assertEquals(letter.toString(), texts.first())
                assertTrue(letter.uppercase() in texts)
            } else assertTrue(letter.toString(), texts.size >= 6)
            assertEquals(texts.size, ids.toSet().size)
        }
    }

    @Test fun partialRankerResultsNeverEraseUsefulFallbacks() {
        val cold = listOf("不", "把", "吧", "被", "并", "部")
        assertSame(cold, InitialCandidateStrip.refine(cold, emptyList()))
        assertEquals(cold, InitialCandidateStrip.refine(cold, listOf("把")))
        assertEquals(listOf("不", "把", "本", "吧", "被", "并"),
            InitialCandidateStrip.refine(cold, listOf("本", "本", "不")))
    }
}
