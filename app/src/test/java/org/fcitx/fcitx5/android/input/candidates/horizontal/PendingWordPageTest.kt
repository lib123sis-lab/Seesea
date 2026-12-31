// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.junit.Test

class PendingWordPageTest {
    @Test fun omittedInteriorPairNeedsAUniqueStrongCompleteReading() {
        val code = "yiqishghuo"
        val hit = AdaptiveCorrection.Hit("一起生活", "yiqishenghuo", 90, 2,
            emptyList(), strong = true, abbreviated = false)
        assertEquals(hit.word, previewOmission(code, listOf(hit)))
        assertNull(previewOmission(code, listOf(hit, hit.copy(strong = false))))
        for (other in listOf(hit.copy(strong = false), hit.copy(abbreviated = true),
            hit.copy(edits = 1), hit.copy(contextBackup = true), hit.copy(missingCityOnset = true),
            hit.copy(substitutions = listOf(1)), hit.copy(target = "en$code"),
            hit.copy(target = "${code}en"), hit.copy(target = "yiqishenghuo1"),
            hit.copy(target = "yiqishinghai"), hit.copy(word = "一起"))) {
            assertNull(previewOmission(code, listOf(other)))
        }
    }

    @Test fun deleteAndRetypeCannotReuseAnOldPageWithTheSameSpelling() {
        val ticket = PendingWordPage("hewei", listOf("何为"), 40)
        assertTrue(ticket.current(40))
        assertFalse(ticket.current(42))
    }

    private val words = listOf("何为", "何谓")
    private val page = PendingWordPage("hewei", words)

    @Test fun spaceSelectsOnlyTheDisplayedHeadAndTapsKeepTheirOwnWord() {
        val ids = page.indices
        assertNotEquals(ids[0], ids[1])
        assertTrue(ids.all(::isPendingWordIndex))
        assertTrue(page.accepts(PENDING_WORD_INDEX, "何为", "hewei", words, words.toTypedArray(), ids))
        assertFalse(page.accepts(PENDING_WORD_INDEX, "何谓", "hewei", words, words.toTypedArray(), ids))
        assertTrue(page.accepts(ids[1], "何谓", "hewei", words, words.toTypedArray(), ids))
        assertFalse(page.accepts(ids[1], "何为", "hewei", words, words.toTypedArray(), ids))
    }

    @Test fun changedSpellingPolicyOrPublishedRowsCannotRedirectAnEarlierPress() {
        val ids = page.indices
        val tap = ids[1]
        assertFalse(page.accepts(tap, "何谓", "hewe", words, words.toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", emptyList(), words.toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", words.reversed(), words.toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", words, words.reversed().toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", words, words.toTypedArray(), intArrayOf(1, 2)))
        assertFalse(isPendingWordIndex(PENDING_WORD_INDEX - 1))
        assertFalse(isPendingWordIndex(PENDING_WORD_INDEX + 3))
    }
}
