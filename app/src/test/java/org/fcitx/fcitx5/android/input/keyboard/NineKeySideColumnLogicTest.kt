/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySideColumnLogicTest {

    private val defaults = listOf("，", "。", "？", "！")

    @Test
    fun idleKeepsShippedOrderWithoutHistory() {
        assertEquals(
            listOf("，", "。", "？", "！"),
            NineKeySideColumnLogic.idleItems(defaults, { 0 }, null),
        )
    }

    @Test
    fun idleOrdersTopSlotsByUsage() {
        val usage = mapOf("！" to 7, "。" to 3, "，" to 1)
        assertEquals(
            listOf("！", "。", "，", "？"),
            NineKeySideColumnLogic.idleItems(defaults, { usage[it] ?: 0 }, null),
        )
    }

    @Test
    fun recentSymbolTakesFourthSlot() {
        val usage = mapOf("！" to 7, "。" to 3, "，" to 1)
        // Even the most-used symbol moves to slot four when it is the most recent one.
        assertEquals(
            listOf("。", "，", "？", "！"),
            NineKeySideColumnLogic.idleItems(defaults, { usage[it] ?: 0 }, "！"),
        )
    }

    @Test
    fun recentSymbolDoesNotDuplicate() {
        // The recent symbol is excluded from the top three, then appended once at slot four.
        assertEquals(
            listOf("。", "？", "！", "，"),
            NineKeySideColumnLogic.idleItems(defaults, { 0 }, "，"),
        )
    }

    @Test
    fun SymbolCandidatesFollowUsageOrder() {
        val day = 86_400_000L
        val now = 1_700_000_000_000L
        // 「！」按次数最多（9 次），但 90 天没用了：9 × 0.5^3 = 1.125；
        // 「。」只有 2 次，但刚用过 —— 衰减后它才是第一位。
        val usage = mapOf("！" to 9, "。" to 2)
        val lastUsed = mapOf("！" to now - 90 * day, "。" to now)
        assertEquals(
            listOf("。", "！", "，", "？"),
            NineKeySideColumnLogic.idleItems(defaults, { usage[it] ?: 0 }, { lastUsed[it] ?: 0L }, null, now),
        )
        // 对照：没有时间戳时仍按纯计数排序，老数据行为不变
        assertEquals(
            listOf("！", "。", "，", "？"),
            NineKeySideColumnLogic.idleItems(defaults, { usage[it] ?: 0 }, null),
        )
    }

    @Test
    fun staleSymbolsNeverDisplaceTheRecentSlot() {
        val day = 86_400_000L
        val now = 1_700_000_000_000L
        val usage = mapOf("！" to 9)
        val lastUsed = mapOf("！" to now - 120 * day)
        assertEquals(
            listOf("，", "。", "？", "！"),
            NineKeySideColumnLogic.idleItems(defaults, { usage[it] ?: 0 }, { lastUsed[it] ?: 0L }, "！", now),
        )
    }

    @Test
    fun idleWithoutDefaultsIsEmpty() {
        assertTrue(NineKeySideColumnLogic.idleItems(emptyList(), { 0 }, "，").isEmpty())
    }

    @Test
    fun widthSnapsToNearestLevel() {
        assertEquals(48, NineKeySideColumnLogic.widthLevelDp(48))
        assertEquals(52, NineKeySideColumnLogic.widthLevelDp(52))
        assertEquals(56, NineKeySideColumnLogic.widthLevelDp(56))
        assertEquals(52, NineKeySideColumnLogic.widthLevelDp(54))
        assertEquals(56, NineKeySideColumnLogic.widthLevelDp(55))
    }

    @Test
    fun widthClampsOutOfRangeValues() {
        assertEquals(48, NineKeySideColumnLogic.widthLevelDp(0))
        assertEquals(48, NineKeySideColumnLogic.widthLevelDp(40))
        assertEquals(56, NineKeySideColumnLogic.widthLevelDp(60))
        assertEquals(56, NineKeySideColumnLogic.widthLevelDp(100))
    }

    @Test
    fun fontScalePicksWiderColumnWithoutStoredWidth() {
        assertEquals(48, NineKeySideColumnLogic.widthForFontScale(1.0f))
        assertEquals(48, NineKeySideColumnLogic.widthForFontScale(1.1f))
        assertEquals(52, NineKeySideColumnLogic.widthForFontScale(1.15f))
        assertEquals(52, NineKeySideColumnLogic.widthForFontScale(1.25f))
        assertEquals(56, NineKeySideColumnLogic.widthForFontScale(1.3f))
    }

    @Test
    fun storedWidthWinsOverFontScale() {
        assertEquals(48, NineKeySideColumnLogic.widthForFontScale(1.3f, 48))
        assertEquals(56, NineKeySideColumnLogic.widthForFontScale(1.0f, 56))
    }

    @Test
    fun letterFilterTogglesOnSecondTap() {
        val first = NineKeySideColumnLogic.nextLetterFilter(null, 'd')
        assertEquals('d', first)
        assertEquals(null, NineKeySideColumnLogic.nextLetterFilter(first, 'd'))
        assertEquals('e', NineKeySideColumnLogic.nextLetterFilter(first, 'e'))
    }

    // M-26 修正：符号窄带 = 一屏 4 项，滚动 0 位露出 ' ; " ……。
    @Test
    fun idleBandStartsWithTheFourShowcaseSymbols() {
        val symbols = NineKeySideColumn.IDLE_SYMBOLS
        assertEquals(4, NineKeySideColumn.IDLE_VISIBLE_SLOTS)
        assertEquals(listOf("'", ";", "\"", "……"), symbols.take(4))
        assertEquals(
            listOf("'", ";", "\"", "……"),
            NineKeySideColumnLogic.visibleIdleSymbols(symbols, scrollY = 0, slotHeight = 100),
        )
    }

    @Test
    fun idleBandAddsMoreSymbolsAfterTheShowcaseWithoutDuplicates() {
        val symbols = NineKeySideColumn.IDLE_SYMBOLS
        assertTrue("滚动带上应有更多符号", symbols.size > 4)
        assertEquals("符号不得重复", symbols.size, symbols.distinct().size)
        assertEquals(
            listOf("～", "？", "！", "，", "。"),
            symbols.subList(4, 9),
        )
    }

    // 滚过整项再点：视觉映射不串位（点击回调本身绑定自己的符号）。
    @Test
    fun idleBandScrollKeepsSymbolMappingAligned() {
        val symbols = NineKeySideColumn.IDLE_SYMBOLS
        // 精确滚 3 项：上沿那项被裁掉半截，可见区从第 4 项开始。
        assertEquals(
            symbols.subList(3, 7),
            NineKeySideColumnLogic.visibleIdleSymbols(symbols, scrollY = 300, slotHeight = 100),
        )
        // 半截滚动时，可见区第一项仍是「刚刚露出下沿」的那一项，不会跳到下一项。
        assertEquals(
            symbols.subList(1, 5),
            NineKeySideColumnLogic.visibleIdleSymbols(symbols, scrollY = 150, slotHeight = 100),
        )
    }

    @Test
    fun idleBandSlotHeightSplitsTheColumnExactly() {
        assertEquals(100, NineKeySideColumnLogic.idleSlotHeight(400) ?: -1)
        assertEquals(4 * 100, 400)
        assertEquals(null, NineKeySideColumnLogic.idleSlotHeight(0))
        assertEquals(null, NineKeySideColumnLogic.idleSlotHeight(400, visibleSlots = 0))
    }
}
