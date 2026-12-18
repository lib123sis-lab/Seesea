/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpSegmenter
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 九键「逐音节回选」的推导测试。
 *
 * 覆盖点：多段/首段/末段回选、chosen 越界、空段、单段降级、数字与文字拼接、标点与 emoji 的
 * 码点计数，以及与 [NineKeySegmentedCandidates.Plan] 的 `remainingAfter` 对齐。
 */
class NineKeySyllableReselectTest {

    private fun section(digits: String, text: String, chosen: Int = 0) =
        NineKeySyllableReselect.Section(digits, text, chosen)

    /** 今天|天气|不错：三段，每段两位数字。 */
    private val threeSections = listOf(
        section("5468", "今天"),
        section("8426", "天气"),
        section("4268", "不错"),
    )

    @Test
    fun multiSectionReselectKeepsEarlierTextAndRemainingDigits() {
        val result = NineKeySyllableReselect.reselect(threeSections, 1)
        assertFalse(result.degraded)
        assertEquals(1, result.targetSection)
        assertEquals("今天", result.keptText)
        assertEquals("天气不错", result.droppedText)
        assertEquals(4, result.dropCount)
        assertEquals("84264268", result.remainingDigits)
        assertEquals(1, result.keptSections)
        assertEquals(2, result.droppedSections)
        assertTrue(result.hasRemainder)
    }

    @Test
    fun firstSectionReselectKeepsNothing() {
        val result = NineKeySyllableReselect.reselect(threeSections, 0)
        assertFalse(result.degraded)
        assertEquals("", result.keptText)
        assertEquals("今天天气不错", result.droppedText)
        assertEquals(6, result.dropCount)
        assertEquals("546884264268", result.remainingDigits)
        assertEquals(0, result.keptSections)
    }

    @Test
    fun lastSectionReselectKeepsEverythingBefore() {
        val result = NineKeySyllableReselect.reselect(threeSections, 2)
        assertFalse(result.degraded)
        assertEquals("今天天气", result.keptText)
        assertEquals("不错", result.droppedText)
        assertEquals(2, result.dropCount)
        assertEquals("4268", result.remainingDigits)
        assertEquals(2, result.keptSections)
        assertEquals(1, result.droppedSections)
    }

    @Test
    fun chosenIndexOutOfBoundsIsClamped() {
        // 第 1 段只给了 1 个候选，chosen 却记成 9：夹到 0，不抛异常。
        val sections = listOf("5468", "8426")
        val result = NineKeySyllableReselect.reselect(sections, listOf(9, -3), 1) { index ->
            if (index == 0) listOf("今天") else listOf("天气", "天启")
        }
        assertFalse(result.degraded)
        assertEquals("今天", result.keptText)
        assertEquals("8426", result.remainingDigits)
    }

    @Test
    fun emptySectionsDegradeToDelete() {
        val result = NineKeySyllableReselect.reselect(emptyList(), 1)
        assertTrue(result.degraded)
        assertEquals("no-sections", result.reason)
        assertEquals(0, result.dropCount)
        assertFalse(result.hasRemainder)
    }

    @Test
    fun singleSectionDegradesToDelete() {
        val result = NineKeySyllableReselect.reselect(listOf(section("5468", "今天")), 0)
        assertTrue(result.degraded)
        assertEquals("single-section", result.reason)
        assertEquals(0, result.dropCount)
    }

    @Test
    fun sectionsWithoutDigitsDegradeToDelete() {
        // 预测词没有数字码，回灌不出 preedit，只能走普通删除。
        val result = NineKeySyllableReselect.reselect(
            listOf(section("", "今天"), section("", "天气")),
            1,
        )
        assertTrue(result.degraded)
        assertEquals("no-digits", result.reason)
    }

    @Test
    fun remainingDigitsAreConcatenated() {
        assertEquals(
            "84264268",
            NineKeySyllableReselect.remainingDigits(threeSections, 1),
        )
        assertEquals("", NineKeySyllableReselect.remainingDigits(threeSections, 9))
    }

    @Test
    fun keptTextIsConcatenated() {
        assertEquals("今天天气", NineKeySyllableReselect.keptText(threeSections, 2))
        assertEquals("", NineKeySyllableReselect.keptText(threeSections, 0))
        assertEquals("", NineKeySyllableReselect.keptText(threeSections, -1))
    }

    @Test
    fun remainingDigitsMatchSegmentedPlan() {
        // 与生产路径同源的 Plan：DP 段 → chips 的 consumed/remaining 必须和回选推导一致。
        val plan = NineKeySegmentedCandidates.Plan(
            digits = "546884264268",
            sections = listOf(
                NineKeySegmentedCandidates.Section("5468", listOf("今天"), 1.0, NineKeyDpSegmenter.Source.FULL),
                NineKeySegmentedCandidates.Section("8426", listOf("天气"), 0.9, NineKeyDpSegmenter.Source.FULL),
                NineKeySegmentedCandidates.Section("4268", listOf("不错"), 0.8, NineKeyDpSegmenter.Source.FULL),
            ),
        )
        // 回选到第 1 段 = 把第 1 段及之后的数字重新放回 preedit，
        // 等价于 chip(sectionIndex = 0).remainingDigits（第一段消耗掉之后剩下的全部数字）。
        val chip = plan.chips().first { it.sectionIndex == 0 }
        val result = NineKeySyllableReselect.reselect(
            listOf(
                section("5468", "今天"),
                section("8426", "天气"),
                section("4268", "不错"),
            ),
            1,
        )
        assertEquals(plan.digits.removePrefix(plan.consumedUpTo(0)), result.remainingDigits)
        assertEquals(chip.remainingDigits, result.remainingDigits)
        assertEquals(plan.consumedUpTo(0), "5468")
    }

    @Test
    fun committedPunctuationIsCountedInDropCount() {
        // 用户在段间打了标点：回选第 2 段要连标点一起退回，码点计数不能把「，」算成两格。
        val sections = listOf(
            section("5468", "今天，"),
            section("8426", "天气"),
        )
        val result = NineKeySyllableReselect.reselect(sections, 1)
        assertEquals("今天，", result.keptText)
        assertEquals("天气", result.droppedText)
        assertEquals(2, result.dropCount)
    }

    @Test
    fun emojiCountsAsOneCodePoint() {
        val sections = listOf(
            section("5468", "今天"),
            section("8426", "😀😀"),
        )
        val result = NineKeySyllableReselect.reselect(sections, 1)
        assertEquals(2, result.dropCount)
        assertEquals("8426", result.remainingDigits)
    }

    @Test
    fun targetSectionIsClampedIntoRange() {
        val result = NineKeySyllableReselect.reselect(threeSections, 99)
        assertFalse(result.degraded)
        assertEquals(2, result.targetSection)
        assertEquals("clamped", result.reason)
        assertEquals("今天天气", result.keptText)
    }

    @Test
    fun labelRoundTripsAndRejectsOrdinaryText() {
        assertEquals("回到第1音节", NineKeySyllableReselect.label(0))
        assertEquals("回到第3音节", NineKeySyllableReselect.label(2))
        assertEquals(0, NineKeySyllableReselect.targetOf("回到第1音节"))
        assertEquals(2, NineKeySyllableReselect.targetOf("回到第3音节"))
        assertNull(NineKeySyllableReselect.targetOf("今天"))
        assertNull(NineKeySyllableReselect.targetOf("回到第0音节"))
        assertNull(NineKeySyllableReselect.targetOf("回到第九音节"))
        assertNull(NineKeySyllableReselect.targetOf("回到第1音节啊"))
    }

    @Test
    fun menuNeedsAtLeastTwoSections() {
        assertTrue(NineKeySyllableReselect.menuTargets(threeSections).isNotEmpty())
        assertEquals(listOf(0, 1, 2), NineKeySyllableReselect.menuTargets(threeSections))
        assertTrue(NineKeySyllableReselect.menuTargets(threeSections.take(1)).isEmpty())
        assertTrue(NineKeySyllableReselect.menuTargets(emptyList()).isEmpty())
        assertNotNull(NineKeySyllableReselect.menuTargets(threeSections))
    }
}
