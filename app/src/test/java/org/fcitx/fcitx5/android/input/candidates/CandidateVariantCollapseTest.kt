/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 清单 G78：候选条折叠「同长、只差一字」的同源变异体。
 */
class CandidateVariantCollapseTest {

    @Test
    fun collapsesCandidatesThatDifferByOneCharacter() {
        val items = listOf("遮山镇快乐", "遮山镇快了", "这时真快乐")

        assertEquals(listOf("遮山镇快乐", "这时真快乐"), CandidateVariantCollapse.collapse(items))
    }

    @Test
    fun keepsCandidatesThatDifferByTwoCharacters() {
        val items = listOf("遮山镇快乐", "遮山填快了")

        assertEquals(items, CandidateVariantCollapse.collapse(items))
    }

    @Test
    fun keepsCandidatesOfDifferentLengths() {
        val items = listOf("这时", "这时真")

        assertEquals(items, CandidateVariantCollapse.collapse(items))
    }

    @Test
    fun keepsTheOriginalOrderOfSurvivingCandidates() {
        val items = listOf("甲乙丙丁", "天地人和", "甲乙丙戊")

        assertEquals(listOf("甲乙丙丁", "天地人和"), CandidateVariantCollapse.collapse(items))
    }

    @Test
    fun maxVariantsTwoKeepsTwoPerFamily() {
        val items = listOf("遮山镇快乐", "遮山镇快了", "遮山镇快落", "完全不同")

        assertEquals(
            listOf("遮山镇快乐", "遮山镇快了", "完全不同"),
            CandidateVariantCollapse.collapse(items, maxVariants = 2),
        )
    }

    @Test
    fun emptyAndSingleItemListsPassThrough() {
        assertTrue(CandidateVariantCollapse.collapse(emptyList()).isEmpty())
        assertEquals(listOf("独苗"), CandidateVariantCollapse.collapse(listOf("独苗")))
    }

    @Test
    fun aWholeFamilyCollapsesToItsFirstMember() {
        val items = listOf("aaaa", "aaab", "aaba", "abaa")

        assertEquals(listOf("aaaa"), CandidateVariantCollapse.collapse(items))
    }

    @Test
    fun shortWordsAreNeverCollapsed() {
        // 1–3 字是用户真正要挑的不同词，不是同源变异体
        assertEquals(listOf("是", "时", "事"), CandidateVariantCollapse.collapse(listOf("是", "时", "事")))
        assertEquals(listOf("不能", "不猛"), CandidateVariantCollapse.collapse(listOf("不能", "不猛")))
        assertEquals(listOf("你好吗", "你好嘛"), CandidateVariantCollapse.collapse(listOf("你好吗", "你好嘛")))
    }

    @org.junit.Test fun independentReadingsSurviveOneCharacterCollapse() {
        val phrases = listOf("等会儿见", "待会儿见")
        org.junit.Assert.assertEquals(phrases, CandidateVariantCollapse.collapse(
            phrases + "哒会儿见", attested = phrases.toSet()))
    }
}
