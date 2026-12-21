/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyExpandedExtras
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import org.fcitx.fcitx5.android.input.ninekey.NineKeyInitialsHint

class NineKeyExpandedShortRecallTest {
    @Test fun explicitLkUsesFrequencyRankedFullPinyinWords() {
        assertEquals(listOf("jj", "ll", "lk"),
            NineKeyInitialsHint.mixedRows("55", "jj", "jj", listOf("ll", "jj", "lk")))
        val asset = listOf(File("src/main/assets/ninekey/initials-ranked.tsv"),
            File("app/src/main/assets/ninekey/initials-ranked.tsv")).first { it.isFile }
        val index = PinyinAbbrevIndex.parse(asset.readLines().asSequence())
        val lk = NineKeyExpandedExtras.selectedInitials(index, "55", "lk")
        assertTrue("lk should include 洛克: $lk", "洛克" in lk)
        assertTrue("55 lk must survive expanded limit", "洛克" in
            NineKeyExpandedExtras.merge(emptyList(), "55", (1..30).map { "先前$it" } + lk))
        assertFalse("jj must not include 洛克", "洛克" in NineKeyExpandedExtras.selectedInitials(index, "55", "jj"))
        assertTrue(NineKeyExpandedExtras.selectedInitials(index, "55", null).isEmpty())
        assertTrue(NineKeyExpandedExtras.selectedInitials(index, "45", "lk").isEmpty())
        assertTrue(NineKeyExpandedExtras.selectedInitials(index, "55", "l").isEmpty())
        assertTrue(NineKeyExpandedExtras.consumesWholeShortRun("55", "55", "洛克", emptyList(), lk, lk))
        assertFalse(NineKeyExpandedExtras.consumesWholeShortRun("55", "56", "洛克", emptyList(), lk, lk))
        assertFalse(NineKeyExpandedExtras.consumesWholeShortRun("55", "55", "洛克", listOf("洛克"), lk, lk))
        assertFalse(NineKeyExpandedExtras.consumesWholeShortRun("55", "55", "洛克", emptyList(), emptyList(), lk))
    }
    @Test fun reserveOnlyExistingExpandedInitialsWithoutChangingTickets() {
        val items = (0..60).map { "词$it" to (-it - 1) }
        val result = NineKeyExpandedExtras.interleaveInitials(items,
            listOf("词40", "词1", "隐藏", "词59", "词50", "词55"), setOf("词40"))
        assertEquals(items.take(10), result.take(10))
        assertEquals(items[59], result[10])
        assertEquals(items[50], result[14])
        assertEquals(items.toSet(), result.toSet())
        assertEquals(items.size, result.size)
        assertEquals(items.filterNot { it.first in setOf("词59", "词50") },
            result.filterNot { it.first in setOf("词59", "词50") })
        assertEquals(items, NineKeyExpandedExtras.interleaveInitials(items, listOf("未知"), emptySet()))
    }

    @Test fun bundledShortInitialsReachExpandedCandidates() {
        val asset = listOf(File("src/main/assets/ninekey/t9-hotword-initials.tsv"),
            File("app/src/main/assets/ninekey/t9-hotword-initials.tsv")).first { it.isFile }
        val table = NineKeyCandidateRules.parseAbbrevTable(asset.readLines().asSequence())
        for ((code, expected) in listOf("45" to "个旧", "667" to "奈曼旗", "65" to "内江")) {
            val hits = NineKeyExpandedExtras.shortInitials(table, code)
            assertTrue("$code should include $expected: $hits", expected in hits)
            assertTrue(hits.size <= 32)
            // The strip and its remaining local candidates precede this exact-initial source;
            // prefix scans follow it. Check the real expanded merge and its 160-item cap.
            val prior = (1..30).map { "先前候选$it" }
            val prefixes = (1..72).map { "前缀候选$it" }
            val expanded = NineKeyExpandedExtras.merge(listOf("首屏"), code, prior + hits + prefixes)
            assertTrue("$expected should survive expanded merge", expected in expanded)
            assertTrue(expanded.size <= NineKeyExpandedExtras.MAX_EXTRA)
            val forgotten = NineKeyExpandedExtras.merge(emptyList(), code, hits,
                isHidden = { it == expected })
            assertFalse("forgotten words must remain hidden", expected in forgotten)
        }
        val wrong = NineKeyExpandedExtras.shortInitials(table, "46")
        assertFalse("exact initials must not match neighbouring codes", "个旧" in wrong)
        assertTrue(NineKeyExpandedExtras.shortInitials(table, "4").isEmpty())
        assertTrue(NineKeyExpandedExtras.shortInitials(table, "4567").isEmpty())
    }
}
