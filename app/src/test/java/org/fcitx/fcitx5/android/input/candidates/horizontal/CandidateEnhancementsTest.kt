/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.correction.NeighborCorrection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateEnhancementsTest {

    @Test
    fun neighborCorrectionProducesAtMostEightSingleKeyVariants() {
        val variants = NeighborCorrection.variants("nihao")
        assertTrue(variants.isNotEmpty())
        assertTrue(variants.size <= NeighborCorrection.MAX_VARIANTS)
        assertEquals(variants.size, variants.toSet().size)
        assertTrue(variants.all { it.length == "nihao".length })
        assertFalse("nihao" in variants)
    }

    @Test
    fun neighborCorrectionIgnoresShortOrNonAsciiInput() {
        assertTrue(NeighborCorrection.variants("n").isEmpty())
        assertTrue(NeighborCorrection.variants("你好").isEmpty())
        assertTrue(NeighborCorrection.variants("ni hao").isEmpty())
    }

    @Test
    fun neighborCorrectionOnlyFillsWhenEngineHasNoCandidate() {
        assertTrue(NeighborCorrection.shouldQuery("zhua", 0))
        assertFalse(NeighborCorrection.shouldQuery("zhua", 1))
        assertFalse(NeighborCorrection.shouldQuery("z", 0))
        // `zhua` 的 z→a 邻键变体正好是 `ahua`（阿华），所以引擎有候选时绝不能查。
        assertTrue(NeighborCorrection.variants("zhua").contains("ahua"))
    }

    @Test
    fun emojiSuggestionMatchesOnlyFullPinyin() {
        assertEquals("😄", EmojiSuggestions.forInput("haha", null))
        assertEquals("👍", EmojiSuggestions.forInput("lihai", null))
        assertEquals(null, EmojiSuggestions.forInput("m", null))
        assertEquals(null, EmojiSuggestions.forInput("zhua", null))
        assertEquals(null, EmojiSuggestions.forInput("jianpan", null))
        assertEquals(null, EmojiSuggestions.forInput("", null))
        assertEquals("🤔", EmojiSuggestions.forInput("sikao", null))
        assertEquals("🤔", EmojiSuggestions.forInput(null, "75"))
    }

    @Test
    fun dedupeKeepsFirstTextAndNativeIndex() {
        val (texts, indices) = CandidateDedupe.dedupe(
            arrayOf("你好", "世界", "你好", "世界", "测试"),
            intArrayOf(0, 1, 2, 3, 4),
        )
        assertEquals(listOf("你好", "世界", "测试"), texts.toList())
        assertEquals(listOf(0, 1, 4), indices.toList())
    }

    @Test
    fun groupsSeparateAtMostTwoBoundaries() {
        assertEquals(
            setOf(2),
            CandidateGroups.separators(
                intArrayOf(CandidateGroups.ENGINE, CandidateGroups.ENGINE, CandidateGroups.ENGLISH)
            )
        )
        assertEquals(
            setOf(2, 4),
            CandidateGroups.separators(
                intArrayOf(
                    CandidateGroups.ENGINE,
                    CandidateGroups.ENGINE,
                    CandidateGroups.SINGLE,
                    CandidateGroups.SINGLE,
                    CandidateGroups.ENGLISH,
                )
            )
        )
        assertEquals(2, CandidateGroups.separators(
            intArrayOf(
                CandidateGroups.ENGINE,
                CandidateGroups.SINGLE,
                CandidateGroups.ENGLISH,
                CandidateGroups.EMOJI,
            )
        ).size)
    }

    @Test
    fun groupOfClassifiesLocalSingleAsciiAndEmoji() {
        assertEquals(CandidateGroups.LOCAL, CandidateGroups.groupOf("你好", -1))
        assertEquals(CandidateGroups.SINGLE, CandidateGroups.groupOf("你", 4))
        assertEquals(CandidateGroups.ENGLISH, CandidateGroups.groupOf("hello", 4))
        assertEquals(CandidateGroups.EMOJI, CandidateGroups.groupOf("😄", 4))
        assertEquals(CandidateGroups.ENGINE, CandidateGroups.groupOf("你好", 4))
    }

    @Test
    fun t9EnglishSuggestRequiresLoadedTable() {
        // Asset loading needs an Android Context; in JVM the table must stay unloaded and silent.
        assertFalse("资产只能在有 Context 时加载", T9EnglishSuggestions.isLoaded())
        assertTrue("未加载时必须静默返回空", T9EnglishSuggestions.suggest("hello", 3).isEmpty())
    }
}
