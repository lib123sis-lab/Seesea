// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStore
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.junit.Assert.*
import org.junit.Test

class NineKeyPagePublisherTest {
    @Test fun shortOperatorSharesItsRunWithNormalWords() {
        val entry = requireNotNull(org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions.find("genhao"))
        assertEquals(listOf("很好", "√", "根号"), NineKeyPagePublisher.operatorPage(
            entry, listOf("很好", "禾苗", "根号"), setOf("很好", "根号"), false, { false }))
    }

    @Test fun splitInitialsAndTailsCannotCompeteWithAnExactWord() {
        fun chip(word: String, idx: Int = 0) =
            org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates.Chip(word, idx, "32", "98426")
        val chips = listOf(chip("东北"), chip("大于"), chip("武汉", 1), chip("大于号"))
        val codes = mapOf("东北" to "3664234", "大于" to "3298", "武汉" to "98426")
        assertEquals(setOf("东北", "武汉"),
            NineKeyPagePublisher.incompatibleFragments("3298426", chips, setOf("大于号"), codes::get))
    }

    @Test fun symbolNameKeepsTheLeaderAndOnlyOneOperatorOnBothPages() {
        val symbol = org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions.match("3298426")
        assertEquals(">", symbol)
        val entry = requireNotNull(org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions.find("3298426"))
        assertEquals("da yu hao", entry.reading)
        fun page(words: List<String>, hidden: String = "") = NineKeyPagePublisher.operatorPage(
            entry, words, setOf("大于号", ">"), true, { it == hidden })
        val offered = page(listOf("东北", "单挑", "武汉", "大于号", "＞"))
        assertEquals(listOf("大于号", ">"), offered)
        assertEquals(listOf(">"), page(listOf("东北"), "大于号"))
        assertEquals(listOf(">", "大于号"), page(listOf("＞", "大于号", ">")))
        assertEquals(listOf(">", "大于号"), page(listOf(">", "大于号", ">")))
        val saved = mutableListOf<String>()
        try {
            NineKeyLocalCandidates.updatePage(offered, emptyList(), listOf("大雨")) { saved.add(it) }
            assertEquals(">", NineKeyLocalCandidates.expandedTexts()[1])
            assertTrue(NineKeyLocalCandidates.commitAt(1))
            assertEquals(listOf(">"), saved)
        } finally {
            NineKeyLocalCandidates.clear()
        }
    }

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
