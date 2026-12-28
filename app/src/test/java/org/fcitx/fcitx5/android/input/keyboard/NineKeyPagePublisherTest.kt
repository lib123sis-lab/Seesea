// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStore
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.junit.Assert.*
import org.junit.Test

class NineKeyPagePublisherTest {
    @Test fun listenerSeesOneDigitRunAndFocusedPageDropsDeepMatches() {
        val store = NineKeyCandidatePoolStore()
        val words = listOf("今天", "今")
        val pages = mutableListOf<List<String>>()
        val listener: () -> Unit = { pages.add(NineKeyLocalCandidates.expandedTexts()) }
        val committed = mutableListOf<String>()
        fun publish(focused: Boolean) {
            val pool = NineKeyPagePublisher.pool("546", words, null, focused, true, listOf("今天", "早"),
                listOf("进"), emptyList(), emptyList(), null, emptyList())
            NineKeyPagePublisher.publish(store, pool, words, emptyList(), emptyList(), null) { committed.add(it) }
        }
        NineKeyLocalCandidates.setChangeListener(listener)
        try {
            NineKeyLocalCandidates.setExpandedExtra(listOf("旧"))
            publish(false)
            assertEquals(listOf("今天"), store.pool!!.sentences)
            assertEquals(words + "进", pages.last())
            assertTrue(NineKeyLocalCandidates.commitAt(2))
            assertEquals(listOf("进"), committed)
            publish(true)
            assertEquals(words, pages.last())
            assertTrue(store.pool!!.sentences.isEmpty())
            assertFalse(NineKeyLocalCandidates.commitAt(2))
        } finally {
            NineKeyLocalCandidates.setChangeListener(null)
            NineKeyLocalCandidates.clear()
        }
    }
}
