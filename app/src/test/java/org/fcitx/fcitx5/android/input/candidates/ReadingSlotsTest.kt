// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingSlotsTest {
    @Test fun adjacentRowsAndEmptySentinel() {
        val slots = ReadingSlots(8)
        val ids = listOf(1, 255, 256, 65535, 65536, 0x808080, 0xffffff)
        ids.forEachIndexed { n, id -> slots[n] = id }
        ids.forEachIndexed { n, id -> assertEquals(id, slots[n]) }
        assertEquals(0, slots[ids.size])
        assertEquals(3L * slots.size, slots.bytes)
    }
}
