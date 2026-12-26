// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class StripFrameLookupsTest {
    @Test fun positiveAndNegativeLookupsOnlyLiveForOneFrame() {
        var reads = 0
        var pinReads = 0
        var selected = "你好"
        fun frame() = StripFrameLookups(
            { code -> reads++; if (code == "nihao") listOf("你好") else emptyList() },
            { pinReads++; listOf(selected) },
        )
        val first = frame()
        assertEquals(listOf("你好"), first.words("nihao"))
        assertTrue(first.words("nihao").isNotEmpty())
        repeat(2) { assertTrue(first.words("nihaoo").isEmpty()) }
        assertEquals(2, reads)
        assertEquals(listOf("你好"), first.pins("nihao"))
        selected = "拟好"
        assertEquals(setOf("你好", "你号"), first.favorites("nihao", setOf("你号")))
        assertEquals(1, pinReads)
        assertEquals(listOf("拟好"), frame().pins("nihao"))
        assertEquals(2, pinReads)
    }

    @Test fun finalOrderKeepsCommitTicketsAndProtectsPins() {
        fun finish(pin: Boolean) = FullSpellingOrder.finish(
            "nihao", arrayOf("你", "你好"), intArrayOf(9, -41), listOf("你好"), emptyList(),
            { _, ticket -> pin && ticket == 9 }, { null },
        )
        assertArrayEquals(arrayOf("你好", "你"), finish(false).words)
        assertArrayEquals(intArrayOf(-41, 9), finish(false).ids)
        assertArrayEquals(intArrayOf(9, -41), finish(true).ids)
    }
}
