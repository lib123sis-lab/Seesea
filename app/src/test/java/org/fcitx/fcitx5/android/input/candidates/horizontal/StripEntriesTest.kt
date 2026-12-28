// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class StripEntriesTest {
    private fun StripEntries.expect(vararg expected: Pair<String, Int>) {
        assertArrayEquals(expected.map { it.first }.toTypedArray(), words)
        assertArrayEquals(expected.map { it.second }.toIntArray(), ids)
    }

    @Test fun mixedScriptKeepsFirstTicketWithoutRewritingTheRawSelection() {
        val page = StripEntries(arrayOf("输入法", "學習", "輸入法", "学习", "张", "張"),
            intArrayOf(-20, 4, 6, -30, -40, 7))
        page.dedupeMixedScript { id, word ->
            when (id) {
                -20 -> "輸入法"
                -30 -> "學習"
                -40 -> word // verbatim contact
                else -> error("native ticket should not be converted")
            }
        }
        page.expect("输入法" to -20, "學習" to 4, "张" to -40, "張" to 7)
    }

    @Test fun singleSourceAndUnrelatedLengthsNeedNoScriptConversion() {
        val words = arrayOf("中国", "输入法")
        val page = StripEntries(words, intArrayOf(-1, -2))
        page.dedupeMixedScript { _, _ -> error("local-only page") }
        assertSame(words, page.words)
        page.insert(0, "來", 2)
        page.dedupeMixedScript { _, _ -> error("different length") }
        page.expect("來" to 2, "中国" to -1, "输入法" to -2)
    }

    @Test fun longPageHasFixedConversionBudget() {
        val page = StripEntries(Array(200) { "字" + (0x4e00 + it).toChar() }, IntArray(200) { -it })
        var calls = 0
        page.dedupeMixedScript { _, word -> calls++; word }
        assertEquals(16, calls)
        assertEquals(200, page.words.size)
    }

    @Test fun repeatedLabelsKeepTheirOwnTicketsDuringEveryReorder() {
        val original = arrayOf("那", "那你", "那", "你")
        val tickets = intArrayOf(12, -4, 31, 9)
        val page = StripEntries(original, tickets)
        page.reorderPrefix(intArrayOf(2, 0, 1))
        page.expect("那" to 31, "那" to 12, "那你" to -4, "你" to 9)
        page.demoteFirst(2)
        page.expect("那" to 12, "那你" to -4, "那" to 31, "你" to 9)
        page.promote(2, 0)
        page.removeAt(1)
        page.insert(1, "纳尼", 67)
        page.expect("那" to 31, "纳尼" to 67, "那你" to -4, "你" to 9)
        page.select(listOf(1, 3, 2))
        page.reorder(intArrayOf(2, 0))
        page.expect("那你" to -4, "纳尼" to 67)
        assertEquals(listOf("那", "那你", "那", "你"), original.toList())
        assertEquals(listOf(12, -4, 31, 9), tickets.toList())
    }

    @Test fun selectionHistoryRestoresBothSlotsUsingOnlyCurrentEngineTickets() {
        val page = StripEntries(arrayOf("何", "和", "何为"), intArrayOf(3, 5, 8))
        val engine = arrayOf("何", "和", "何为", "合围")
        val ids = intArrayOf(3, 5, 8, 13)
        page.restoreSelections("何为", "合围", engine, ids) { false }
        page.expect("何为" to 8, "合围" to 13, "何" to 3, "和" to 5)
        page.restoreSelections("何为", "何为", engine, ids) { false }
        page.expect("何为" to 8, "合围" to 13, "何" to 3, "和" to 5)
        assertEquals(listOf(3, 5, 8, 13), ids.toList())
    }

    @Test fun hiddenStaleAndUnpairedTicketsCannotBeReintroduced() {
        val page = StripEntries(arrayOf("我"), intArrayOf(8))
        val engine = arrayOf("我去", "我区")
        val ids = intArrayOf(29)
        page.restoreSelections("我去", "我区", engine, ids) { it == "我去" }
        page.restoreSelections("无此词", null, engine, ids) { false }
        page.expect("我" to 8)
        page.restoreSelections(null, "我去", engine, ids) { false }
        page.expect("我" to 8, "我去" to 29)
    }

    @Test fun detachIsolatesBothArraysEvenWhenNoRankingApplies() {
        val source = arrayOf("你家")
        val ids = intArrayOf(22)
        val page = StripEntries(source, ids)
        page.reorder(null)
        page.reorderPrefix(null)
        page.detach()
        page.words[0] = "拟价"
        page.ids[0] = 23
        assertEquals("你家", source.single())
        assertEquals(22, ids.single())
    }
}
