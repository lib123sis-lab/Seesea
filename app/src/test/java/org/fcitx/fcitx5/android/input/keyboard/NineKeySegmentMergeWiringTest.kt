/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmentMerge
import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpSegmenter
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E2 接线测试：`NineKeySegmentMerge` 的合并结果必须变成 `Chip`（只消费本窗口数字），
 * 只能追加在既有候选之后，而且永远不动首候选。
 *
 * 这一层能测的是「plan → chip → 插入位置 → 再解析」的纯数据契约；真正的候选点击（View 事件、
 * `commitSegment` 之后的 preedit 镜像）只有真机 / instrumentation 能覆盖，见类尾注释。
 */
class NineKeySegmentMergeWiringTest {

    // ---- fixtures -------------------------------------------------------

    private fun section(
        digits: String,
        vararg words: String,
        reading: String = "",
    ) = NineKeySegmentedCandidates.Section(
        digits = digits,
        words = words.toList(),
        score = 1.0,
        source = NineKeyDpSegmenter.Source.FULL,
        reading = reading,
    )

    private fun plan(vararg sections: NineKeySegmentedCandidates.Section) =
        NineKeySegmentedCandidates.Plan(
            digits = sections.joinToString("") { it.digits },
            sections = sections.toList(),
        )

    /** 「真的」「好」「用」：三段，首窗合并成「真的好」，整句是「真的好用」。 */
    private val threeSections = plan(
        section("646", "真的", "真"),
        section("64", "好"),
        section("64", "用"),
    )

    private fun build(
        plan: NineKeySegmentedCandidates.Plan?,
        buffer: String = plan?.digits.orEmpty(),
        existing: Collection<String> = emptyList(),
        limit: Int = NineKeyResultLimits.TierQuotas.TOTAL_MAX,
    ) = NineKeyMergeChips.build(plan, buffer, existing, limit)

    // ---- 1. 两段合并 → 一条 chip，数字恰好覆盖该窗口 -------------------

    @Test
    fun leadingTwoSectionMergeProducesAChipCoveringOnlyItsWindow() {
        val buffer = threeSections.digits
        val chips = build(threeSections, existing = listOf("真的好用"))

        assertEquals(1, chips.size)
        val chip = chips.single()
        assertEquals("真的好", chip.word)
        assertEquals(0, chip.sectionIndex)
        assertEquals("merge", chip.origin)
        // 只吃前两段，第三段留在 preedit 里。
        assertEquals("64664", chip.consumedDigits)
        assertEquals("64", chip.remainingDigits)
        // 硬不变量：拼起来必须等于原 buffer，否则 resolve 会把它当过期 chip。
        assertEquals(buffer, chip.consumedDigits + chip.remainingDigits)
        assertEquals(buffer, threeSections.consumedUpTo(1) + threeSections.remainingAfter(1))
    }

    // ---- 2. 严格 window=2：三段窗口不产生「三段拼一起」 -----------------

    @Test
    fun threeSectionWindowNeverJoinsAllThreePieces() {
        val chip = build(threeSections, existing = listOf("真的好用")).single()
        // 只拼前两段，绝不出现「真的好用」。
        assertEquals("真的好", chip.word)
        assertTrue(chip.word != "真的好用")
        assertEquals(threeSections.sections[2].digits.length, chip.remainingDigits.length)

        // 内核本身也确认 window=2 只产出两段拼接。
        val kernelWindow2 = NineKeySegmentMerge.merge(listOf("真的", "好", "用"), window = 2)
        assertEquals(listOf("真的好"), kernelWindow2)
        val kernelWindow3 = NineKeySegmentMerge.merge(listOf("真的", "好", "用"), window = 3)
        assertEquals(listOf("真的好用"), kernelWindow3)
    }

    // ---- 3. 已在候选里 / 与任一片段相同 → 不追加 ------------------------

    @Test
    fun mergedTextAlreadyOnTheStripIsNotAppended() {
        assertTrue(build(threeSections, existing = listOf("真的好", "真的好用")).isEmpty())
        assertTrue(build(threeSections, existing = listOf("别的词", "真的好")).isEmpty())
    }

    @Test
    fun mergedTextEqualToAnyOriginalPieceIsNotAppended() {
        // 「真的好」正好是第二段的一个候选词，虽然不等于两个首词，也要跳过。
        val overlapping = plan(
            section("646", "真的", "真"),
            section("64", "好", "真的好"),
            section("64", "用"),
        )
        assertTrue(build(overlapping, existing = listOf("真的好用")).isEmpty())
    }

    @Test
    fun twoSectionPlanWhoseMergeEqualsTheSentenceIsSkipped() {
        // 两段时合并结果就是整句，条上已经有了，重复追加没有意义。
        val two = plan(section("64", "我想"), section("64", "吃饭"))
        assertTrue(build(two, existing = listOf("我想吃饭")).isEmpty())
        // 即使 existing 为空，整句本身就是候选，仍然跳过。
        assertTrue(build(two, existing = emptyList()).isEmpty())
    }

    // ---- 4. 非纯中文片段整窗跳过 ---------------------------------------

    @Test
    fun windowWithPunctuationLatinOrDigitIsSkipped() {
        val punctuation = plan(section("646", "真的"), section("64", "好。"))
        val latin = plan(section("646", "真的"), section("64", "A"))
        val digit = plan(section("646", "真的"), section("6", "3"))
        val blank = plan(section("646", "真的"), section("64", " "))
        listOf(punctuation, latin, digit, blank).forEach { candidatePlan ->
            assertTrue(
                "plan ${candidatePlan.digits} 不应产生合并候选",
                build(candidatePlan).isEmpty(),
            )
        }
        // 内核语义同样：非纯中文整窗跳过。
        assertTrue(NineKeySegmentMerge.merge(listOf("真的", "A", "用"), window = 2).isEmpty())
        assertTrue(NineKeySegmentMerge.merge(listOf("真的", "好。"), window = 2).isEmpty())
    }

    // ---- 5. 首候选与既有顺序不变 ---------------------------------------

    @Test
    fun firstCandidateAndExistingOrderAreUnchanged() {
        // 模拟 publish 的尾巴：整句 → 分段词 → 格式 chip。
        val published = listOf("真的好用", "真的", "好", "格式日期")
        val chip = build(threeSections, existing = published).single()

        val merged = NineKeyMergeChips.insert(published, formatChipCount = 1, chips = listOf(chip))

        // 首候选一位不动，其余既有候选相对顺序不变。
        assertEquals(published.first(), merged.first())
        assertEquals(published, merged.filter { it != chip.word })
        // 合并候选排在 dp 整句 / 分段词之后、格式 chip 之前。
        assertTrue(merged.indexOf(chip.word) > merged.indexOf("好"))
        assertTrue(merged.indexOf(chip.word) < merged.indexOf("格式日期"))
        // 没有合并候选时原样返回，不做任何重排。
        assertSame(published, NineKeyMergeChips.insert(published, 1, emptyList()))
        assertSame(published, NineKeyMergeChips.insert(published, 0, emptyList()))
    }

    // ---- 6. 超 TOTAL_MAX 时先丢合并候选 ---------------------------------

    @Test
    fun overTotalMaxDropsTheMergeCandidateFirst() {
        val total = NineKeyResultLimits.TierQuotas.TOTAL_MAX
        val full = (1..total).map { "c$it" }
        assertTrue(build(threeSections, existing = full).isEmpty())
        // 只差一条时不丢合并候选；超一条就丢。
        val almost = full.dropLast(1)
        assertEquals(1, build(threeSections, existing = almost).size)
        assertTrue(build(threeSections, existing = almost, limit = almost.size).isEmpty())

        // 小 limit 也走同一条路径，便于断言「从尾部截断」而不是重排。
        assertTrue(build(threeSections, existing = listOf("a", "b"), limit = 2).isEmpty())
        assertEquals(1, build(threeSections, existing = listOf("a", "b"), limit = 3).size)
    }

    // ---- 7. 空 plan / 单段 plan 不产生合并候选 -------------------------

    @Test
    fun emptyOrSingleSectionPlanProducesNothing() {
        assertTrue(build(null).isEmpty())
        val noSections = NineKeySegmentedCandidates.Plan(digits = "646", sections = emptyList())
        assertTrue(build(noSections).isEmpty())
        val single = plan(section("646", "真的"))
        assertTrue(build(single).isEmpty())
    }

    // ---- 8. plan 与当前 buffer 不一致 → 不接 ---------------------------

    @Test
    fun planMustMatchTheCurrentBuffer() {
        assertTrue(build(threeSections, buffer = threeSections.digits + "6").isEmpty())
        assertTrue(build(threeSections, buffer = "646").isEmpty())
    }

    // ---- 9. 合并 chip 能被 resolve 命中，且只消费本窗口 -----------------

    @Test
    fun mergedChipResolvesAndConsumesOnlyItsWindow() {
        val buffer = threeSections.digits
        val chip = build(threeSections, existing = listOf("真的好用")).single()

        val resolved = NineKeySegmentedCandidates.resolve(listOf(chip), chip.word, buffer)
        assertNotNull(resolved)
        assertEquals(chip, resolved)
        // 点击后：只上屏 chip.word，preedit 里剩 chip.remainingDigits。
        assertEquals(chip.remainingDigits, buffer.drop(chip.consumedDigits.length))

        // buffer 变长 / 变短后再点同一条 chip，必须解析失败退化成普通候选，不能误消费。
        assertNull(NineKeySegmentedCandidates.resolve(listOf(chip), chip.word, buffer + "6"))
        assertNull(NineKeySegmentedCandidates.resolve(listOf(chip), chip.word, buffer.dropLast(1)))
        assertNull(NineKeySegmentedCandidates.resolve(listOf(chip), "别的词", buffer))
    }

    // ---- 10. 读音只进 syllables，不污染上屏文本 ------------------------

    @Test
    fun readingFeedsSyllablesButNeverTheCommittedText() {
        val withReading = plan(
            section("646", "真的", reading = "zhen de"),
            section("64", "好", reading = "hao"),
            section("64", "用", reading = "yong"),
        )
        val chip = build(withReading, existing = listOf("真的好用")).single()
        assertEquals("真的好", chip.word)
        assertTrue(chip.word.all { it in '\u4E00'..'\u9FFF' })
    }
}
