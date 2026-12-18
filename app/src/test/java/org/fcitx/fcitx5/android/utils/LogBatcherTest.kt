// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class LogBatcherTest {

    private val flushed = mutableListOf<List<String>>()

    @Test
    fun flushesWhenFull() {
        val batcher = LogBatcher(maxLines = 2) { flushed += it }
        batcher.append("a")
        batcher.append("b")
        batcher.append("c")
        assertEquals(listOf(listOf("a", "b")), flushed)
        assertEquals(1, batcher.queued)
    }

    @Test
    fun manualFlushIsIdempotent() {
        val batcher = LogBatcher(maxLines = 8) { flushed += it }
        batcher.append("x")
        batcher.flush()
        batcher.flush()
        assertEquals(listOf(listOf("x")), flushed)
        assertEquals(0, batcher.queued)
    }

    @Test
    fun emptyBatchDoesNotCallSink() {
        val batcher = LogBatcher { flushed += it }
        batcher.flush()
        assertEquals(0, flushed.size)
    }
}