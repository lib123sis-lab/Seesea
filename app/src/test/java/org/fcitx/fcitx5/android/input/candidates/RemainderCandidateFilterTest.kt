/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class RemainderCandidateFilterTest {

    @Test
    fun normalizeKeepsPlainLettersOnly() {
        assertEquals("shuchu", RemainderCandidateFilter.normalize("shu chu"))
        assertEquals("nibushi", RemainderCandidateFilter.normalize("nǐ bù shì"))
        assertEquals("", RemainderCandidateFilter.normalize("候选"))
        assertEquals("abc", RemainderCandidateFilter.normalize("a-b_c1 2 3"))
    }

    @Test
    fun remainderOfMixedPreeditTakesTheLettersAfterTheLastHanzi() {
        assertEquals("shuchu", RemainderCandidateFilter.remainderOf("候选shuchu"))
        assertEquals("", RemainderCandidateFilter.remainderOf("候选"))
        assertEquals("", RemainderCandidateFilter.remainderOf(null))
        assertEquals("abc", RemainderCandidateFilter.remainderOf("abc"))
    }

    @Test
    fun emptyRemainderNeverFilters() {
        val texts = listOf("候选输出", "输出")
        assertEquals(texts, RemainderCandidateFilter.apply(texts, ""))
    }

    @Test
    fun unknownReadingsFallBackToTheOriginalList() {
        // 生僻字符拿不到读音时不能把候选条清空。
        val texts = listOf("\uE000", "\uE001")
        assertEquals(texts, RemainderCandidateFilter.apply(texts, "shuchu"))
    }
}
