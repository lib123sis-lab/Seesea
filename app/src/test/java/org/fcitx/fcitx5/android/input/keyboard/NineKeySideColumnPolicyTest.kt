/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * G73：九键左栏只接受「按键映射」类条目（2–4 个字母的读音/字面提示），
 * 页码计数行与截断的整句候选必须被 [NineKeySideColumnPolicy.sanitize] 丢掉。
 */
class NineKeySideColumnPolicyTest {

    private fun hint(text: String, initials: String = text) =
        NineKeySideSegmentation(text = text, rawIndex = 0, initials = initials, candidateCount = 1)

    @Test
    fun pageNumberIsDropped() {
        // 真机截图里的 `17/17` 是 typed/max 计数行，含 `/`，不是按键映射。
        assertEquals(
            emptyList<NineKeySideSegmentation>(),
            NineKeySideColumnPolicy.sanitize(listOf(hint("17/17"))),
        )
        // 纯数字同样丢弃。
        assertEquals(
            emptyList<NineKeySideSegmentation>(),
            NineKeySideColumnPolicy.sanitize(listOf(hint("17"))),
        )
        // 计数行文本本身也过同一个判定。
        assertNull(NineKeySideColumnPolicy.counterText(17, 17))
    }

    @Test
    fun truncatedWholeSentenceIsDropped() {
        // 17 位串的整句候选会被 48dp 的列截成 `找到工…`；源头就是这类超长文本。
        assertEquals(
            emptyList<NineKeySideSegmentation>(),
            NineKeySideColumnPolicy.sanitize(listOf(hint("找到工作了吗"))),
        )
        // 与候选条当前整句首候选完全相同的条目也是候选，不是按键映射。
        assertEquals(
            emptyList<NineKeySideSegmentation>(),
            NineKeySideColumnPolicy.sanitize(listOf(hint("找到工作")), currentSentence = "找到工作"),
        )
        assertNull(NineKeySideColumnPolicy.activeWord("找到工作了吗", wholeSentence = "找到工作了吗"))
    }

    @Test
    fun letterHintsZrAndXsAreKept() {
        val zr = hint("zr")
        val xs = hint("xs")
        val kept = NineKeySideColumnPolicy.sanitize(listOf(zr, xs))
        assertEquals(listOf("zr", "xs"), kept.map { it.text })
        assertSame(zr, kept[0])
        assertSame(xs, kept[1])
    }

    @Test
    fun longSyllablesFitButWholeSentencesDoNot() {
        val rows = listOf("shang", "zhuang", "shanghai", "找到工作了吗").map { hint(it) }
        assertEquals(rows.take(2), NineKeySideColumnPolicy.sanitize(rows))
    }

    @Test
    fun emptyListStaysEmpty() {
        assertEquals(
            emptyList<NineKeySideSegmentation>(),
            NineKeySideColumnPolicy.sanitize(emptyList()),
        )
    }

    @Test
    fun allFilteredReturnsEmpty() {
        val junk = listOf(
            hint("17/17"),
            hint("17"),
            hint("找到工作了吗"),
            hint(""),
        )
        assertEquals(
            emptyList<NineKeySideSegmentation>(),
            NineKeySideColumnPolicy.sanitize(junk, currentSentence = "找到工作了吗"),
        )
    }

    @Test
    fun acceptedItemsKeepTheirOrder() {
        val rows = listOf(
            hint("zr"),
            hint("17/17"),
            hint("xs"),
            hint("找到工作了吗"),
            hint("wq"),
        )
        assertEquals(
            listOf("zr", "xs", "wq"),
            NineKeySideColumnPolicy.sanitize(rows).map { it.text },
        )
    }
}
