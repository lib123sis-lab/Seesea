/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.macro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyMacrosTest {

    private fun macros(vararg pairs: Pair<String, String>) =
        pairs.map { KeyMacro(it.first, it.second) }

    @Test
    fun parsesSpaceAndTabSeparatedEntries() {
        val raw = """
            brb 马上回来
            tmr	明天见
            ty 谢谢
        """.trimIndent()
        assertEquals(
            macros("brb" to "马上回来", "tmr" to "明天见", "ty" to "谢谢"),
            KeyMacros.parse(raw)
        )
    }

    @Test
    fun ignoresCommentAndBlankLinesWithoutCountingThemAsInvalid() {
        val raw = """
            # 这一行是注释

            #另一个注释，后面没有空格
            brb 马上回来

        """.trimIndent()
        val result = KeyMacros.parseDetailed(raw)
        assertEquals(macros("brb" to "马上回来"), result.macros)
        assertEquals(0, result.skippedLines)
        assertEquals(0, result.duplicateLines)
        assertEquals(0, result.truncatedLines)
    }

    @Test
    fun keepsFirstEntryForRepeatedTrigger() {
        val raw = """
            brb 第一条
            brb 第二条
            BRB 大小写不同，是另一个触发词
        """.trimIndent()
        val result = KeyMacros.parseDetailed(raw)
        assertEquals(
            macros("brb" to "第一条", "BRB" to "大小写不同，是另一个触发词"),
            result.macros
        )
        assertEquals(1, result.duplicateLines)
    }

    @Test
    fun keepsOnlyFirstMaxMacrosAndCountsTheRest() {
        val raw = (0 until KeyMacros.MAX_MACROS + 7)
            .joinToString("\n") { "k$it 展开$it" }
        val result = KeyMacros.parseDetailed(raw)
        assertEquals(KeyMacros.MAX_MACROS, result.macros.size)
        assertEquals("展开0", result.macros.first().expansion)
        assertEquals("展开${KeyMacros.MAX_MACROS - 1}", result.macros.last().expansion)
        assertEquals(7, result.truncatedLines)
    }

    @Test
    fun skipsLinesThatBreakARuleAndCountsThem() {
        val raw = """
            brb 马上回来
            只有一个词
            ab  #展开可以包含井号
            a#b 触发词里的井号非法
            这一行有九个字的触发词 太长了
            tmr	 前面多余的空格会被吃掉
        """.trimIndent()
        val result = KeyMacros.parseDetailed(raw)
        assertEquals(
            macros("brb" to "马上回来", "ab" to "#展开可以包含井号", "tmr" to "前面多余的空格会被吃掉"),
            result.macros
        )
        assertEquals(3, result.skippedLines)
        assertNull(KeyMacros.find(result.macros, "这一行有九个字的触发词"))
    }

    @Test
    fun rejectsTriggersThatContainHashOrWhitespace() {
        val raw = """
            a#b 井号
            ab　cd 全角空格
            ok 正常
        """.trimIndent()
        val result = KeyMacros.parseDetailed(raw)
        assertEquals(macros("ok" to "正常"), result.macros)
        assertEquals(2, result.skippedLines)
    }

    @Test
    fun rejectsTriggerOfMaxLengthPlusOneAndKeepsMaxLength() {
        val allowed = "a".repeat(KeyMacros.MAX_TRIGGER)
        val rejected = "b".repeat(KeyMacros.MAX_TRIGGER + 1)
        val result = KeyMacros.parseDetailed("$allowed 短\n$rejected 长")
        assertEquals(macros(allowed to "短"), result.macros)
        assertEquals(1, result.skippedLines)
    }

    @Test
    fun rejectsEmptyAndOverlongExpansions() {
        val overlong = "长".repeat(KeyMacros.MAX_EXPANSION + 1)
        val result = KeyMacros.parseDetailed("a \nb $overlong\nc 有效")
        assertEquals(macros("c" to "有效"), result.macros)
        assertEquals(2, result.skippedLines)
    }

    @Test
    fun keepsSpacesInsideExpansionAndTrimsItsEdges() {
        val result = KeyMacros.parseDetailed("brb   马上  回来   ")
        assertEquals(macros("brb" to "马上  回来"), result.macros)
        assertEquals(0, result.skippedLines)
    }

    @Test
    fun formatRoundTripsAParsedTable() {
        val raw = """
            # 注释不参与往返
            brb 马上回来
            tmr	明天见
            brb 重复项
            坏行没有展开
            hi 空格  保留
        """.trimIndent()
        val parsed = KeyMacros.parse(raw)
        val reparsed = KeyMacros.parse(KeyMacros.format(parsed))
        assertEquals(parsed, reparsed)
        // Stable: formatting the round-tripped table changes nothing.
        assertEquals(KeyMacros.format(parsed), KeyMacros.format(reparsed))
    }

    @Test
    fun formatNormalizesUntrimmedAndRepeatedEntries() {
        val formatted = KeyMacros.format(
            listOf(
                KeyMacro("brb", "  马上回来  "),
                KeyMacro("brb", "第二条"),
                KeyMacro("坏 #触发词", "展开"),
                KeyMacro("good", "  "),
                KeyMacro("tmr", "明天见"),
            )
        )
        assertEquals("brb 马上回来\ntmr 明天见", formatted)
        assertEquals(
            macros("brb" to "马上回来", "tmr" to "明天见"),
            KeyMacros.parse(formatted)
        )
    }

    @Test
    fun findReturnsTheEnabledEntryForAnExactTrigger() {
        val table = macros("brb" to "马上回来", "tmr" to "明天见")
        assertEquals(KeyMacro("brb", "马上回来"), KeyMacros.find(table, "brb"))
    }

    @Test
    fun findIsCaseSensitive() {
        val table = macros("brb" to "马上回来")
        assertEquals(KeyMacro("brb", "马上回来"), KeyMacros.find(table, "brb"))
        assertNull(KeyMacros.find(table, "BRB"))
        assertNull(KeyMacros.find(table, "brb 马上回来"))
        assertNull(KeyMacros.find(table, "br"))
    }

    @Test
    fun findSkipsDisabledEntries() {
        val table = listOf(
            KeyMacro("brb", "马上回来", enabled = false),
            KeyMacro("brb", "备用写法"),
        )
        assertEquals(KeyMacro("brb", "备用写法"), KeyMacros.find(table, "brb"))
        assertNull(KeyMacros.find(listOf(KeyMacro("brb", "马上回来", enabled = false)), "brb"))
    }

    @Test
    fun emptyInputYieldsEmptyTableAndEmptySerialization() {
        assertEquals(emptyList<KeyMacro>(), KeyMacros.parse(""))
        assertEquals(emptyList<KeyMacro>(), KeyMacros.parse("  \n\t\n# 只有注释\n"))
        assertEquals("", KeyMacros.format(emptyList()))
        assertNull(KeyMacros.find(emptyList(), "brb"))
    }

    @Test
    fun newEntriesAreEnabledByDefault() {
        assertTrue(KeyMacros.parse("brb 马上回来").single().enabled)
    }

    @Test
    fun roundTripHoldsForEveryBoundaryEntry() {
        val table = listOf(
            KeyMacro("a", "x"),
            KeyMacro("12345678", "八个字的触发词"),
            KeyMacro("符号", "#井号开头 的展开"),
            KeyMacro("全角", "中文 与 ascii 混排"),
        )
        assertEquals(table, KeyMacros.parse(KeyMacros.format(table)))
    }
}
