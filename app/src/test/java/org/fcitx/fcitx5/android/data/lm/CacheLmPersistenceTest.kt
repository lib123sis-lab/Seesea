/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheLmPersistenceTest {

    @Test
    fun snapshotRoundTripsWordAndPairCounts() {
        val first = CacheLm()
        first.noteCommitted(listOf("我们", "今天", "学习"))
        first.noteCommitted(listOf("我们", "明天", "学习"))
        val lines = first.snapshot()
        assertTrue(lines.any { it.startsWith("u\t我们\t2") })
        assertTrue(lines.any { it.startsWith("b\t今天\t学习\t1") })

        val second = CacheLm()
        second.restore(lines)
        assertEquals(2, second.wordCount("我们"))
        assertEquals(1, second.pairCount("今天", "学习"))
        assertTrue(second.bonus("今天", "学习") > 0.0)
    }

    @Test
    fun malformedLinesAreIgnored() {
        val cache = CacheLm()
        cache.restore(
            listOf(
                "u\t我们\t2",
                "u\tbroken",
                "b\t今天\t学习\tnot-a-number",
                "b\t今天\t学习\t1",
                "x\t1\t2\t3",
                "",
            )
        )
        assertEquals(2, cache.wordCount("我们"))
        assertEquals(1, cache.pairCount("今天", "学习"))
    }

    @Test
    fun restoreCapsTheCounters() {
        val cache = CacheLm()
        cache.restore(listOf("u\t我们\t999999"))
        assertEquals(CacheLm.MAX_COUNT, cache.wordCount("我们"))
    }

    @Test
    fun clearEmptiesTheCounters() {
        val cache = CacheLm()
        cache.noteCommitted(listOf("我们", "今天"))
        cache.clear()
        assertEquals(0, cache.wordCount("我们"))
        assertEquals(0, cache.pairCount("我们", "今天"))
    }
}
