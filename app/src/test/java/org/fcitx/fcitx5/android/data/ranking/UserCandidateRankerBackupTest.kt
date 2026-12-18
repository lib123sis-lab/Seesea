/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UserCandidateRankerBackupTest {

    private class MemoryStorage(var content: String? = null) : UserCandidateRanker.Storage {
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
        }
    }

    private fun ranker(storage: MemoryStorage, now: Long = 1_000L) =
        UserCandidateRanker(storage, clock = { now })

    private fun entry(code: String, word: String, count: Double, lastUsed: Long) =
        UserCandidateRanker.Entry(code, word, count, lastUsed)

    @Test
    fun parseBackupMergesDuplicateRowsWithLargerCount() {
        val parsed = UserCandidateRanker.parseBackup(
            "ni\tnihao\t3.0\t100\nni\tnihao\t5.0\t200\n"
        )
        assertNotNull(parsed)
        assertEquals(1, parsed!!.size)
        assertEquals(5.0, parsed[0].count, 0.0)
        assertEquals(200L, parsed[0].lastUsedMs)
    }

    @Test
    fun parseBackupRejectsMalformedLines() {
        assertNull(UserCandidateRanker.parseBackup("ni\tnihao\t3.0\n"))
        assertNull(UserCandidateRanker.parseBackup("ni\tnihao\t-1.0\t100\n"))
        assertNull(UserCandidateRanker.parseBackup("ni\tnihao\tNaN\t100\n"))
        assertNull(UserCandidateRanker.parseBackup("ni\tnihao\t3.0\t-5\n"))
        assertNull(UserCandidateRanker.parseBackup(" \t \t1.0\t1\n"))
        assertEquals(0, UserCandidateRanker.parseBackup("")!!.size)
    }

    @Test
    fun mergeKeepsLargerCountAndNewerTimestamp() {
        val storage = MemoryStorage("ni\tnihao\t3.0\t100\n")
        val ranker = ranker(storage)
        val changed = ranker.merge(listOf(
            entry("NI", "nihao", 2.0, 50L),
            entry("ni", "nihao", 9.0, 300L)
        ))
        assertEquals(1, changed)
        val row = ranker.entries().single()
        assertEquals(9.0, row.count, 0.0)
        assertEquals(300L, row.lastUsedMs)
    }

    @Test
    fun mergeNeverLowersLocalUsage() {
        val storage = MemoryStorage("ni\tnihao\t9.0\t300\n")
        val ranker = ranker(storage)
        assertEquals(0, ranker.merge(listOf(entry("ni", "nihao", 1.0, 10L))))
        val row = ranker.entries().single()
        assertEquals(9.0, row.count, 0.0)
        assertEquals(300L, row.lastUsedMs)
    }

    @Test
    fun mergeAddsUnknownRows() {
        val storage = MemoryStorage("")
        val ranker = ranker(storage)
        val changed = ranker.merge(listOf(entry("hao", "好", 2.0, 7L)))
        assertEquals(1, changed)
        assertEquals("好", ranker.entries().single().word)
    }

    @Test
    fun exportTsvRoundTripsThroughParseBackup() {
        val storage = MemoryStorage("ni\tnihao\t3.0\t100\nhao\t好\t1.5\t200\n")
        val ranker = ranker(storage)
        val exported = ranker.exportTsv()
        val parsed = UserCandidateRanker.parseBackup(exported)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.size)
        assertEquals(setOf("nihao", "好"), parsed.map { it.word }.toSet())
    }
}
