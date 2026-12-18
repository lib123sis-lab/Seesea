/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM guards for the whole-dictionary fallback table (`t9-all.txt`).
 *
 * The table is only a last resort after index/full/abbrev produced nothing, so these tests pin
 * the contract that matters there: prefix-only matches, deterministic completion order, no
 * duplicates, bounded walk, and a graceful empty table before the third shard is loaded.
 */
class NineKeyAllTest {

    private val alphabet = "23456789"

    private fun digitsOf(value: Int, width: Int): String {
        var remaining = value
        return buildString(width) {
            repeat(width) {
                append(alphabet[remaining % alphabet.length])
                remaining /= alphabet.length
            }
        }
    }

    @Test
    fun prefixMatchesShorterCompletionsFirst() {
        val table = NineKeyAll.parse(
            sequenceOf(
                "5328=可不可以",
                "53285=考不考虑",
                "532855=口不口",
            )
        )
        val out = ArrayList<String>()
        assertEquals(3, table.appendPrefix("5328", out, 10))
        // The exact key comes first because shorter keys sort before longer completions.
        assertEquals(listOf("可不可以", "考不考虑", "口不口"), out)
    }

    @Test
    fun dedupesWordsAcrossKeysAndAgainstTheDestination() {
        val table = NineKeyAll.parse(
            sequenceOf(
                "5328=可不可以",
                "53285=可不可以|考不考虑",
            )
        )
        val out = ArrayList<String>()
        out += "可不可以"
        assertEquals(1, table.appendPrefix("5328", out, 10))
        assertEquals(listOf("可不可以", "考不考虑"), out)
    }

    @Test
    fun respectsTheMaximumAndSkipsInvalidLines() {
        val table = NineKeyAll.parse(
            sequenceOf(
                "# comment",
                "",
                "2=单字",
                "532x=坏键",
                "=空键",
                "5328=",
                "abc=非数字",
                "5328=可不可以",
                "53285=考不考虑",
                "532855=口不口",
            )
        )
        assertEquals(3, table.size)
        assertTrue(table.hasKey("5328"))
        assertFalse(table.hasKey("2"))
        val out = ArrayList<String>()
        assertEquals(1, table.appendPrefix("5328", out, 1))
        assertEquals(listOf("可不可以"), out)
    }

    @Test
    fun walkStopsAtTheBoundedKeyLimit() {
        val table = NineKeyAll.parse(
            (0 until 600).asSequence().map { i -> ("2222" + digitsOf(i, 4)) to "候选$i" }
                .map { (key, word) -> "$key=$word" }
        )
        val out = ArrayList<String>()
        assertEquals(NineKeyAll.PREFIX_WALK_LIMIT, table.appendPrefix("2222", out, 10_000))
        assertEquals(512, out.size)
        assertEquals(out.size, out.toSet().size)
    }

    @Test
    fun emptyTableReturnsZeroForEverything() {
        val table = NineKeyAll.parse(emptySequence())
        assertEquals(0, table.size)
        assertFalse(table.hasKey("5328"))
        val out = ArrayList<String>()
        assertEquals(0, table.appendPrefix("5328", out, 10))
        assertEquals(0, table.appendPrefix("5", out, 10))
        assertTrue(table.approximateBytes() > 0L)
    }

    @Test
    fun approximateBytesScalesWithTheTable() {
        val empty = NineKeyAll.parse(emptySequence())
        val table = NineKeyAll.parse(sequenceOf("5328=可不可以|考不考虑"))
        assertTrue(table.approximateBytes() > empty.approximateBytes())
        assertTrue(table.approximateBytes() >= 2L * "可不可以".length)
    }
}
