// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CorrectionBackupTest {
    @Test fun onlyDisplaceBrokenUnprotectedStatements() {
        val answer = "你在杭州吗"
        for (bad in listOf("逆转咒骂", "你们再按海马", "你去过哦金马"))
            assertEquals(true, CorrectionBackup.brokenQuestion(arrayOf(bad, answer, "你"), answer))
        for (literal in listOf("你在", "你在杭州", "你在邗沟吗", "你在北京嗎", "你在哪呢", "OK啦"))
            assertEquals(false, CorrectionBackup.brokenQuestion(arrayOf(literal, answer), answer))
        assertEquals(false, CorrectionBackup.brokenQuestion(arrayOf("逆转咒骂", answer, "你在北京吗"), answer))
    }

    private val ticket = -115_200
    private val placeholder = -999

    private fun place(words: Array<String>, ids: IntArray, literal: Boolean = true) =
        CorrectionBackup.place(words, ids, "公式", ticket, placeholder, literal) { _, id -> id == -42 }

    @Test fun exactHeadKeepsItsLiveTicketAndOtherWordsKeepTheirOrder() {
        val words = arrayOf("公司", "公私", "公")
        val ids = intArrayOf(17, 8, 0)
        val result = requireNotNull(place(words, ids))
        assertEquals(listOf("公司", "公式", "公私", "公"), result.first.toList())
        assertArrayEquals(intArrayOf(17, ticket, 8, 0), result.second)
        assertEquals(listOf("公司", "公私", "公"), words.toList())
        assertArrayEquals(intArrayOf(17, 8, 0), ids)
    }

    @Test fun aNativePrefixDuplicateUsesTheWholeReadingTicketOnce() {
        for (words in listOf(arrayOf("公司", "公式", "公"), arrayOf("公司", "公", "公式"))) {
            val ids = IntArray(words.size) { if (words[it] == "公") 8 else it }
            val result = requireNotNull(place(words, ids))
            assertEquals(listOf("公司", "公式", "公"), result.first.toList())
            assertArrayEquals(intArrayOf(0, ticket, 8), result.second)
        }
    }

    @Test fun userChoicesAndExistingLeadersAreNeverReplaced() {
        val words = arrayOf("公司", "公私", "公式")
        for (i in words.indices) assertNull(place(words, IntArray(3) { if (it == i) -42 else it }))
        assertNull(place(arrayOf("公式", "公司"), intArrayOf(9, 7)))
        assertNull(place(words, intArrayOf(0)))
    }

    @Test fun competingGapFollowsTheFirstWithoutOverwritingIt() {
        val words = arrayOf("欧", "欧亚大陆", "鸥", "亚欧大陆")
        val ids = intArrayOf(4, ticket, 5, 6)
        fun insert() = CorrectionBackup.place(words, ids, "亚欧大陆", ticket - 1,
            placeholder, false, slot = 2) { _, id -> id == -42 }
        val result = requireNotNull(insert())
        assertEquals(listOf("欧", "欧亚大陆", "亚欧大陆", "鸥"), result.first.toList())
        assertArrayEquals(intArrayOf(4, ticket, ticket - 1, 5), result.second)
        ids[2] = -42
        assertNull(insert())
    }

    @Test fun aContextBackupNeedsTheLiteralButAnOrdinaryCorrectionCanStandAlone() {
        for ((words, ids) in listOf(emptyArray<String>() to intArrayOf(), arrayOf("…") to intArrayOf(placeholder))) {
            assertNull(place(words, ids))
            val result = requireNotNull(place(words, ids, literal = false))
            assertEquals(listOf("公式"), result.first.toList())
            assertArrayEquals(intArrayOf(ticket), result.second)
        }
        val result = requireNotNull(place(arrayOf("公"), intArrayOf(0), literal = false))
        assertEquals(listOf("公", "公式"), result.first.toList())
        assertArrayEquals(intArrayOf(0, ticket), result.second)
    }
}
