/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 主条 / 展开页 / 切分栏共用同一份键盘快照 [NineKeyLocalCandidates]。
 *
 * 之前这三处各自读自己的列表：主条读 `texts()`，展开页读 `expandedTexts()`，切分栏用
 * `segmentChipAt()` 反解标签。任何一处顺序或成员不一致，用户就会看到「点了主条第 3 条却上了
 * 别的词」。这里把三条不变量钉住：
 *
 * 1. 展开页 = 主条 + 额外深前缀词，且主条是它的前缀（第一屏完全一致）；
 * 2. 分段标签必须能在当前数字串下反解出 chip，串一变就失效（不能上屏错段）；
 * 3. 重排只改变顺序，不增删成员。
 */
class NineKeyStripConsistencyTest {

    @Before
    fun reset() {
        NineKeyLocalCandidates.clear()
    }

    private fun commit(word: String) = Unit

    @Test
    fun expandedWindowKeepsTheStripAsItsPrefix() {
        val strip = listOf("今天", "今天天气", "今天天气很")
        NineKeyLocalCandidates.update(strip, ::commit)
        NineKeyLocalCandidates.setExpandedExtra(listOf("今天天气", "天气", "今天"))

        val expanded = NineKeyLocalCandidates.expandedTexts()
        assertEquals(strip, expanded.take(strip.size))
        assertEquals(listOf("今天", "今天天气", "今天天气很", "天气"), expanded)
    }

    @Test
    fun expandedExtraEqualToStripDoesNotGrowTheList() {
        val strip = listOf("你好", "拟好")
        NineKeyLocalCandidates.update(strip, ::commit)
        NineKeyLocalCandidates.setExpandedExtra(strip)

        assertEquals(strip, NineKeyLocalCandidates.texts())
        assertSame(NineKeyLocalCandidates.texts(), NineKeyLocalCandidates.expandedTexts())
    }

    @Test
    fun segmentChipResolvesOnlyWhileTheDigitRunStillMatches() {
        NineKeyLocalCandidates.update(listOf("今天", "金泰"), ::commit)
        NineKeyLocalCandidates.setSegmentPlan(
            chips = listOf(
                NineKeySegmentedCandidates.Chip(
                    word = "今天",
                    sectionIndex = 0,
                    consumedDigits = "5468426",
                    remainingDigits = "842674",
                ),
                NineKeySegmentedCandidates.Chip(
                    word = "天气",
                    sectionIndex = 1,
                    consumedDigits = "842674",
                    remainingDigits = "",
                ),
            ),
            sections = listOf(listOf("今天"), listOf("天气")),
        )

        assertEquals(2, NineKeyLocalCandidates.segmentChips().size)
        assertEquals("今天", NineKeyLocalCandidates.segmentChipAt("今天", "5468426842674")?.word)
        // 串变长/变短之后旧标签必须失效，否则会按上一轮的段位消耗数字。
        assertNull(NineKeyLocalCandidates.segmentChipAt("今天", "546842684267"))
        assertNull(NineKeyLocalCandidates.segmentChipAt("今天", "54684268426745"))
        // 不属于任何一段的标签也不该被解析。
        assertNull(NineKeyLocalCandidates.segmentChipAt("金泰", "5468426842674"))
    }

    @Test
    fun reorderKeepsExactlyTheSameMembers() {
        val strip = listOf("a", "b", "c")
        NineKeyLocalCandidates.update(strip, ::commit)

        NineKeyLocalCandidates.reorderTo(listOf("c", "a", "不在列表里"))

        val after = NineKeyLocalCandidates.texts()
        assertEquals(listOf("c", "a", "b"), after)
        assertEquals(strip.toSet(), after.toSet())
    }

    @Test
    fun pinnedReorderKeepsExactlyTheSameMembers() {
        val strip = listOf("甲", "乙", "丙")
        NineKeyLocalCandidates.update(strip, ::commit)

        NineKeyLocalCandidates.reorderByPinned(listOf("丙"))

        assertEquals(listOf("丙", "甲", "乙"), NineKeyLocalCandidates.texts())
    }

    @Test
    fun clearDropsStripExpandedWordsAndSegmentsTogether() {
        NineKeyLocalCandidates.update(listOf("今天"), ::commit)
        NineKeyLocalCandidates.setExpandedExtra(listOf("天气"))
        NineKeyLocalCandidates.setSegmentPlan(
            chips = listOf(
                NineKeySegmentedCandidates.Chip("今天", 0, "5468426", "842674"),
            ),
            sections = listOf(listOf("今天")),
        )

        NineKeyLocalCandidates.clear()

        assertTrue(NineKeyLocalCandidates.texts().isEmpty())
        assertTrue(NineKeyLocalCandidates.expandedTexts().isEmpty())
        assertTrue(NineKeyLocalCandidates.segmentChips().isEmpty())
        assertTrue(NineKeyLocalCandidates.segmentSections().isEmpty())
        assertNull(NineKeyLocalCandidates.code())
        assertNull(NineKeyLocalCandidates.segmentationPreview())
    }
}
