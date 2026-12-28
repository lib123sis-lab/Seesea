// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CandidateSession
import org.fcitx.fcitx5.android.input.candidates.Layer
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.junit.Assert.*
import org.junit.Test

class StripPublicationTest {
    @Test fun sliceAndSnapshotRetainOriginalTicketsAcrossPageAndSessionChanges() {
        val strip = StripPublication()
        val words = arrayOf("就", "家", "见", "几")
        val ids = intArrayOf(12, -1, 7, 5)
        strip.publish(words, ids, 21, emptyList(), 1, "5", "j") { _, _ -> Layer.PREFIX }
        val page = StripPublication.slice(words, ids, StripPageSlice.slice(words.size, 2, 1))
        assertArrayEquals(arrayOf("见", "几"), page.words)
        assertArrayEquals(intArrayOf(7, 5), page.ids)
        assertEquals(ids.toList(), strip.frame.items.map { it.index })
        val old = strip.session.current()
        assertEquals(CandidateSession.Origin.NINE_KEY_LOCAL, old.items[1].origin)
        assertEquals(CandidateSession.Origin.ENGINE, old.items[0].origin)
        assertTrue(strip.renewTickets(12))
        assertFalse(strip.renewTickets(12))
        assertTrue(strip.renewTickets(13))
        strip.publish(arrayOf("ji"), intArrayOf(NineKeyLocalCandidates.PLACEHOLDER_INDEX),
            0, emptyList(), 0, null, null) { _, _ -> Layer.PREFIX }
        assertTrue(strip.session.current().isEmpty())
        assertNull(strip.session.commit(old.token, "就"))
        strip.clear()
        assertEquals(0, strip.frame.total)
        assertTrue(strip.frame.items.isEmpty())
    }

    @Test fun emailDropdownContainsAllPagesAndOnlyVisibleLabelsAreSelectableInSession() {
        val strip = StripPublication()
        val email = listOf("a.test", "b.test", "c.test")
        val lastPage = StripPublication.emailIndices(1, start = 2)
        strip.publish(arrayOf(email[2]), lastPage, 1, email, 0, null, null) { _, _ -> Layer.PREFIX }
        assertEquals(email, strip.frame.texts.toList())
        assertArrayEquals(intArrayOf(-107000, -107001, -107002), strip.frame.ids)
        assertEquals(strip.frame.ids[2], lastPage.single())
        assertEquals(3, strip.frame.total)
        assertEquals("c.test", strip.session.current().items.single().text)
    }

    @Test fun verifiedPrefixFollowsCorrectionAndKeepsNativeAlternatives() {
        val words = arrayOf("今天好", "今天天", "今", "今天", "今日")
        val ids = intArrayOf(2, -115000, 4, 6, 7)
        val page = StripPublication.focusedPage(words, ids, 0..4, setOf("今天", "今日"),
            emptyList(), "今天好", "今天") { false }
        assertArrayEquals(arrayOf("今天好", "今天天", "今天", "今日"), page.words)
        assertArrayEquals(intArrayOf(2, -115000, -105300, 7), page.ids)
        assertArrayEquals(arrayOf("今天好", "今天天", "今", "今天", "今日"), words)
        assertArrayEquals(intArrayOf(2, -115000, 4, 6, 7), ids)
    }
}
