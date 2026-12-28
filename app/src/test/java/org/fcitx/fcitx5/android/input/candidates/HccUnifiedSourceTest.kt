/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateHit
import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.fcitx.fcitx5.android.core.candidates.CandidateQuerySource

import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.UnifiedChipMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 三.3B: the 26-key strip takes its aux chips from [UnifiedCandidateSource]. These tests pin the
 * contract the component relies on: fixed source order, chip-type mapping, the limit, a single
 * empty source not suppressing the rest, and the on-by-default switch.
 */
class HccUnifiedSourceTest {

    private fun stub(kind: CandidateKind, vararg texts: String): CandidateQuerySource =
        object : CandidateQuerySource {
            override val kind: CandidateKind = kind

            override fun query(prefix: String, limit: Int): List<CandidateHit> =
                texts.asSequence().take(limit).map { CandidateHit(it, kind) }.toList()
        }

    private fun source(
        learning: CandidateQuerySource = stub(CandidateKind.LEARNING),
        contact: CandidateQuerySource = stub(CandidateKind.CONTACT),
        clipboard: CandidateQuerySource = stub(CandidateKind.CLIPBOARD),
        emoji: CandidateQuerySource = stub(CandidateKind.EMOJI),
        table: CandidateQuerySource = stub(CandidateKind.NINEKEY_TABLE),
        limit: Int = UnifiedCandidateSource.DEFAULT_LIMIT,
    ): UnifiedCandidateSource =
        UnifiedCandidateSource.fromSources(learning, contact, clipboard, emoji, table, limit)

    @Test
    fun unifiedSourceFeedsEveryTypedAuxChip() {
        val hits = source(
            learning = stub(CandidateKind.LEARNING, "你们"),
            contact = stub(CandidateKind.CONTACT, "张三"),
            clipboard = stub(CandidateKind.CLIPBOARD, "你好，我是小明"),
            emoji = stub(CandidateKind.EMOJI, "😊"),
            table = stub(CandidateKind.NINEKEY_TABLE, "表词"),
        ).query("ni", UnifiedCandidateSource.DEFAULT_LIMIT)

        assertEquals(listOf("你们", "张三", "你好，我是小明", "😊", "表词"), hits.map { it.text })
        val chips = hits.mapNotNull { hit -> UnifiedChipMapping.of(hit.kind)?.let { hit.text to it } }
        assertEquals(
            listOf(
                "你们" to CandidateChipType.NORMAL,
                "张三" to CandidateChipType.CONTACT,
                "你好，我是小明" to CandidateChipType.NORMAL,
                "😊" to CandidateChipType.EMOJI,
            ),
            chips
        )
        // Fixed factory order: learning > contact > clipboard > emoji, table last.
        assertTrue(hits.indexOfFirst { it.kind == CandidateKind.LEARNING } <
            hits.indexOfFirst { it.kind == CandidateKind.CONTACT })
        assertTrue(hits.indexOfFirst { it.kind == CandidateKind.CONTACT } <
            hits.indexOfFirst { it.kind == CandidateKind.CLIPBOARD })
        assertTrue(hits.indexOfFirst { it.kind == CandidateKind.CLIPBOARD } <
            hits.indexOfFirst { it.kind == CandidateKind.EMOJI })
    }

    @Test
    fun limitIsHonouredAfterMerging() {
        // Every source has more than its budget slice, so the merge (not a source) caps the page.
        val hits = source(
            learning = stub(CandidateKind.LEARNING, "甲", "乙", "丙", "丁"),
            contact = stub(CandidateKind.CONTACT, "张三", "李四"),
            clipboard = stub(CandidateKind.CLIPBOARD, "剪贴板一", "剪贴板二"),
            emoji = stub(CandidateKind.EMOJI, "😊", "😄"),
            table = stub(CandidateKind.NINEKEY_TABLE, "表词一", "表词二"),
            limit = 5,
        ).query("ni", 5)
        assertEquals(5, hits.size)
        // Budget slices: 5/12 of every source weight, at least one each.
        assertEquals(1, hits.count { it.kind == CandidateKind.LEARNING })
        assertEquals(1, hits.count { it.kind == CandidateKind.CONTACT })
    }

    @Test
    fun oneEmptySourceDoesNotSuppressTheOthers() {
        val hits = source(
            learning = stub(CandidateKind.LEARNING, "你们"),
            contact = stub(CandidateKind.CONTACT),
            emoji = stub(CandidateKind.EMOJI, "😊"),
        ).query("ni", UnifiedCandidateSource.DEFAULT_LIMIT)
        assertEquals(listOf("你们", "😊"), hits.map { it.text })
        assertFalse(hits.any { it.kind == CandidateKind.CONTACT })
    }

    @Test
    fun tableHitsNeverBecomeStripChips() {
        assertNull(UnifiedChipMapping.of(CandidateKind.NINEKEY_TABLE))
        assertNull(UnifiedChipMapping.of(CandidateKind.HORIZONTAL_TABLE))
        assertNull(UnifiedChipMapping.of(CandidateKind.ENGINE))
        assertEquals(CandidateChipType.NORMAL, UnifiedChipMapping.of(CandidateKind.LEARNING))
        assertEquals(CandidateChipType.NORMAL, UnifiedChipMapping.of(CandidateKind.CLIPBOARD))
        assertEquals(CandidateChipType.CONTACT, UnifiedChipMapping.of(CandidateKind.CONTACT))
        assertEquals(CandidateChipType.EMOJI, UnifiedChipMapping.of(CandidateKind.EMOJI))
    }

    @Test
    fun contactSnapshotSourceFiltersByPrefix() {
        val hits = ContactsCandidateSource(names = { listOf("张三", "张伟", "李四") })
            .query("张", UnifiedCandidateSource.DEFAULT_LIMIT)
        assertEquals(listOf("张三", "张伟"), hits.map { it.text })
        assertTrue(hits.all { it.kind == CandidateKind.CONTACT })
        assertEquals(CandidateChipType.CONTACT, UnifiedChipMapping.of(hits.first().kind))
    }

    @Test
    fun unifiedSwitchDefaultsOn() {
        assertTrue(CandidateEnhancements.unifiedSourcesEnabled(null))
        assertTrue(CandidateEnhancements.unifiedSourcesEnabled(true))
        assertFalse(CandidateEnhancements.unifiedSourcesEnabled(false))
        assertEquals("unified_sources", CandidateEnhancements.PREF_UNIFIED_SOURCES)
        assertEquals("candidate_enhancements", CandidateEnhancements.PREF_FILE)
    }
}
