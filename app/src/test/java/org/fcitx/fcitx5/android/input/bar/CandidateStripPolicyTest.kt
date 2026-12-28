/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements

import org.junit.Assert.assertEquals
import org.junit.Test
import org.fcitx.fcitx5.android.data.keycustom.HandleMode

class CandidateStripPolicyTest {
    @org.junit.Test fun liftOnlyCollapsesAnIdleTypingKeyboard() {
        fun hidden(lift: Boolean = true, main: Boolean = true, translating: Boolean = false,
                   composing: Boolean = false, local: Boolean = false, inline: Boolean = false) =
            CandidateStripPolicy.collapseIdle(lift, main, translating, composing, local, inline)
        org.junit.Assert.assertTrue(hidden())
        for (visible in listOf(hidden(false), hidden(main = false), hidden(translating = true),
            hidden(composing = true), hidden(local = true), hidden(inline = true)))
            org.junit.Assert.assertFalse(visible)
    }

    @Test
    fun engineCandidatesNeedActivePreedit() {
        assertEquals(true, CandidateStripPolicy.showStrip(false, true, false))
        assertEquals(false, CandidateStripPolicy.showStrip(true, true, false))
    }

    @Test
    fun localCandidatesKeepStripAliveWithoutPreedit() {
        assertEquals(true, CandidateStripPolicy.showStrip(true, false, true))
        assertEquals(true, CandidateStripPolicy.showStrip(true, true, true))
        assertEquals(true, CandidateStripPolicy.showStrip(false, false, true))
    }

    @Test
    fun emptyEverythingMeansNoStrip() {
        assertEquals(false, CandidateStripPolicy.showStrip(true, false, false))
    }

    @Test
    fun localCandidatesKeepCompositionOpen() {
        assertEquals(false, CandidateStripPolicy.effectivePreeditEmpty(true, true))
        assertEquals(true, CandidateStripPolicy.effectivePreeditEmpty(true, false))
        assertEquals(false, CandidateStripPolicy.effectivePreeditEmpty(false, false))
    }

    @Test
    fun nineKeyArrowAppearsForExactlyTwoLocalChoices() {
        // Item 111: the engine total is 0 for keyboard-owned nine-key runs, so the old
        // `total > stripCount` rule hid the arrow even when the expanded list had two entries.
        assertEquals(
            true,
            CandidateStripPolicy.showExpandButtonForRun(
                nineKeyLocalActive = true,
                localExpandedCount = 2,
                engineTotal = 0,
                stripCount = 1
            )
        )
    }

    @Test
    fun nineKeyArrowHiddenForSingleLocalChoice() {
        assertEquals(
            false,
            CandidateStripPolicy.showExpandButtonForRun(
                nineKeyLocalActive = true,
                localExpandedCount = 1,
                engineTotal = 0,
                stripCount = 1
            )
        )
    }

    @Test
    fun hiddenWordStripStillLetsUsersExpandTheOnlyCandidate() {
        for (mode in listOf(HandleMode.HIDDEN, HandleMode.OFF)) {
            assertEquals(true, CandidateStripPolicy.showExpandButtonForRun(true, 1, 0, 1, mode))
            assertEquals(false, CandidateStripPolicy.showExpandButtonForRun(true, 0, 0, 0, mode))
            assertEquals(true, CandidateStripPolicy.showExpandButtonForRun(false, 0, 1, 1, mode))
        }
    }

    @Test
    fun engineCandidatesKeepPagerRule() {
        // 26-key: the arrow still follows the engine pager, not the local list.
        assertEquals(
            true,
            CandidateStripPolicy.showExpandButtonForRun(
                nineKeyLocalActive = false,
                localExpandedCount = 0,
                engineTotal = 9,
                stripCount = 3
            )
        )
        assertEquals(
            false,
            CandidateStripPolicy.showExpandButtonForRun(
                nineKeyLocalActive = false,
                localExpandedCount = 0,
                engineTotal = 3,
                stripCount = 3
            )
        )
    }

    @Test
    fun abbrevChipsOnlyForShortLettersWhenEngineHasRoom() {
        // 一.1: zgdx 是 2–6 个纯字母、引擎为 0 时查简拼
        assertEquals(true, CandidateStripPolicy.showAbbrevChips("zgdx", 0, false, false))
        assertEquals(true, CandidateStripPolicy.showAbbrevChips("zgdx", 7, false, false))
        // 引擎候选已经足够多、九键本地候选存在、英文模式：不追加
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("zgdx", 8, false, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("zgdx", 0, true, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("zgdx", 0, false, true))
        // 长度/字符不合格
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("z", 0, false, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("abcdefg", 0, false, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("zg dx", 0, false, false))
    }

    @Test
    fun longConsonantAbbreviationsCanCompeteWithAFullEnginePage() {
        assertEquals(true, CandidateStripPolicy.showAbbrevChips("kfzjsw", 16, false, false))
        assertEquals(true, CandidateStripPolicy.showAbbrevChips("ZGRMG", 16, false, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("nihao", 16, false, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("kfzjsw", 16, true, false))
        assertEquals(false, CandidateStripPolicy.showAbbrevChips("kfzjsw", 16, false, true))
    }

    @Test
    fun spellChipsOnlyWhenEngineIsEmptyAndSpellingEnabled() {
        // 二.4: nihaoo 是 2–20 个纯字母、引擎为 0、开关打开
        assertEquals(true, CandidateStripPolicy.showSpellChips("nihaoo", 0, true, false, false))
        // 引擎已有候选：preedit 能映射成词，不再叠加拼写建议
        assertEquals(false, CandidateStripPolicy.showSpellChips("nihaoo", 1, true, false, false))
        // 设置页关掉「拼写建议」
        assertEquals(false, CandidateStripPolicy.showSpellChips("nihaoo", 0, false, false, false))
        // 英文模式 / 九键本地候选存在
        assertEquals(false, CandidateStripPolicy.showSpellChips("nihaoo", 0, true, true, false))
        assertEquals(false, CandidateStripPolicy.showSpellChips("nihaoo", 0, true, false, true))
        // 长度/字符不合格
        assertEquals(false, CandidateStripPolicy.showSpellChips("n", 0, true, false, false))
        assertEquals(false, CandidateStripPolicy.showSpellChips("ni hao", 0, true, false, false))
    }

    @Test
    fun contextOrderIsStableAndIgnoresBrokenScores() {
        // 二.1：分数高的在前；同分保持引擎原序（稳定排序）。
        assertEquals(
            listOf(1, 3, 2, 0),
            CandidateContextOrder.order(doubleArrayOf(0.1, 1.0, 0.2, 1.0)).toList()
        )
        // 全同分时完全是恒等排列。
        assertEquals(listOf(0, 1, 2), CandidateContextOrder.order(DoubleArray(3)).toList())
        // NaN/inf 不能把候选顶到最前，按中性 0.0 处理并保持原序。
        assertEquals(
            listOf(1, 0, 2),
            CandidateContextOrder.order(doubleArrayOf(Double.NaN, 0.5, Double.POSITIVE_INFINITY)).toList()
        )
        assertEquals(0, CandidateContextOrder.order(DoubleArray(0)).size)
        assertEquals(listOf(0), CandidateContextOrder.order(doubleArrayOf(0.7)).toList())
    }

    @Test
    fun contextScoringDefaultsOn() {
        // 二.1：开关默认开；设置页写入 false 时关闭。
        assertEquals(true, CandidateEnhancements.contextScoringEnabled(null))
        assertEquals(true, CandidateEnhancements.contextScoringEnabled(true))
        assertEquals(false, CandidateEnhancements.contextScoringEnabled(false))
    }

    @Test
    fun emojiEntryChipOnlyForChineseStrip() {
        // 二.7：中文 26 键常驻 😊 入口；九键本地候选与英文布局都不放行。
        assertEquals(false, CandidateEmoji.showEntry(false, hasCandidates = false))
        assertEquals(true, CandidateEmoji.showEntry(false, hasCandidates = true))
        assertEquals(true, CandidateEmoji.showEntry(false, false))
        assertEquals(false, CandidateEmoji.showEntry(true, false))
        assertEquals(false, CandidateEmoji.showEntry(false, true))
        assertEquals(false, CandidateEmoji.showEntry(true, true))
        // 最近表情优先，其次默认 😊；索引必须避开 aux/emoji 负索引区间。
        assertEquals("😀", CandidateEmoji.entryGlyph(listOf("😀", "😁")))
        assertEquals("😊", CandidateEmoji.entryGlyph(emptyList()))
        // 入口索引是固定保留值，且不能被误判成 aux(-100000 起) 或 emoji 联想(-99999)。
        assertEquals(-99_998, CandidateEmoji.ENTRY_INDEX)
        assertEquals(true, CandidateEmoji.ENTRY_INDEX > -100_000)
        assertEquals(true, CandidateEmoji.ENTRY_INDEX != -99_999)
    }

    @Test
    fun preferPhraseDefaultsOnInTheStripPrefsFile() {
        // m03782：精确短语提升的开关沿用 candidate_enhancements/prefer_phrase，默认开启。
        assertEquals("prefer_phrase", CandidateEnhancements.PREF_PREFER_PHRASE)
        assertEquals("candidate_enhancements", CandidateEnhancements.PREF_FILE)
        assertEquals(true, CandidateEnhancements.preferPhraseEnabled(null))
        assertEquals(true, CandidateEnhancements.preferPhraseEnabled(true))
        assertEquals(false, CandidateEnhancements.preferPhraseEnabled(false))
    }
}
