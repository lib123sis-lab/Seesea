// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateHit
import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.fcitx.fcitx5.android.core.candidates.CandidateQuerySource

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedCandidateSourceFactoryTest {

    private class RecordingSource(
        override val kind: CandidateKind,
        private val texts: List<String>,
        private val failing: Boolean = false,
    ) : CandidateQuerySource {

        var lastLimit: Int = -1
            private set

        override fun query(prefix: String, limit: Int): List<CandidateHit> {
            lastLimit = limit
            if (failing) error("$source exploded")
            return texts.map { CandidateHit(it, kind, priority, source) }
        }
    }

    private fun factory(
        learning: CandidateQuerySource = RecordingSource(CandidateKind.LEARNING, emptyList()),
        contact: CandidateQuerySource = RecordingSource(CandidateKind.CONTACT, emptyList()),
        clipboard: CandidateQuerySource = RecordingSource(CandidateKind.CLIPBOARD, emptyList()),
        emoji: CandidateQuerySource = RecordingSource(CandidateKind.EMOJI, emptyList()),
        table: CandidateQuerySource = RecordingSource(CandidateKind.NINEKEY_TABLE, emptyList()),
        limit: Int = UnifiedCandidateSource.DEFAULT_LIMIT,
    ): UnifiedCandidateSource =
        UnifiedCandidateSource.fromSources(learning, contact, clipboard, emoji, table, limit)

    @Test
    fun assemblesSourcesInFixedPriorityOrder() {
        val source = factory(
            learning = RecordingSource(CandidateKind.LEARNING, listOf("微信")),
            contact = RecordingSource(CandidateKind.CONTACT, listOf("张三")),
            clipboard = RecordingSource(CandidateKind.CLIPBOARD, listOf("hello")),
            emoji = RecordingSource(CandidateKind.EMOJI, listOf("😀")),
            table = RecordingSource(CandidateKind.NINEKEY_TABLE, listOf("河北")),
        )
        val hits = source.query("a", 32)
        assertEquals(listOf("微信", "张三", "hello", "😀", "河北"), hits.map { it.text })
        assertEquals(listOf(0, 1, 2, 3, 4), hits.map { it.priority })
    }

    @Test
    fun deduplicatesKeepingHighestRank() {
        val hits = factory(
            learning = RecordingSource(CandidateKind.LEARNING, listOf("微信")),
            table = RecordingSource(CandidateKind.NINEKEY_TABLE, listOf("微信", "河北")),
        ).query("a", 32)
        assertEquals(listOf("微信", "河北"), hits.map { it.text })
        assertEquals(CandidateKind.LEARNING, hits.first().kind)
        assertEquals(1, hits.count { it.text == "微信" })
    }

    @Test
    fun failingSourceDoesNotHideOthers() {
        val hits = factory(
            learning = RecordingSource(CandidateKind.LEARNING, listOf("微信")),
            contact = RecordingSource(CandidateKind.CONTACT, emptyList(), failing = true),
            clipboard = RecordingSource(CandidateKind.CLIPBOARD, listOf("hello")),
            emoji = RecordingSource(CandidateKind.EMOJI, listOf("😀")),
            table = RecordingSource(CandidateKind.NINEKEY_TABLE, listOf("河北")),
        ).query("a", 32)
        assertEquals(listOf("微信", "hello", "😀", "河北"), hits.map { it.text })
        assertTrue(hits.none { it.kind == CandidateKind.CONTACT })
    }

    @Test
    fun splitsLimitAcrossSources() {
        val learning = RecordingSource(CandidateKind.LEARNING, emptyList())
        val contact = RecordingSource(CandidateKind.CONTACT, emptyList())
        val clipboard = RecordingSource(CandidateKind.CLIPBOARD, emptyList())
        val emoji = RecordingSource(CandidateKind.EMOJI, emptyList())
        val table = RecordingSource(CandidateKind.NINEKEY_TABLE, emptyList())

        factory(learning, contact, clipboard, emoji, table, limit = 24).query("a", 24)

        // 权重 3:2:1:1:5，合计 12 份；24 条预算 => 6 / 4 / 2 / 2 / 10。
        assertEquals(6, learning.lastLimit)
        assertEquals(4, contact.lastLimit)
        assertEquals(2, clipboard.lastLimit)
        assertEquals(2, emoji.lastLimit)
        assertEquals(10, table.lastLimit)
    }
}
