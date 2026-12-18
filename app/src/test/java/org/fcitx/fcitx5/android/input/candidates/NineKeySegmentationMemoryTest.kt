/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NineKeySegmentationMemoryTest {

    @Test
    fun encodeDecodeRoundTrip() {
        val memory = NineKeySegmentationMemory.decode("")
        memory.lock("64426", "ni hao")
        memory.lock("97", "zhan shuang")

        val decoded = NineKeySegmentationMemory.decode(memory.encode())

        assertEquals("ni hao", decoded.initialsFor("64426"))
        assertEquals("zhan shuang", decoded.initialsFor("97"))
        assertEquals(2, decoded.size())
    }

    @Test
    fun lockReplacesExistingEntryAndMovesItToTheEnd() {
        val memory = NineKeySegmentationMemory.decode("")
        memory.lock("64", "ni")
        memory.lock("97", "zhan shuang")
        memory.lock("64", "mi")

        assertEquals("mi", memory.initialsFor("64"))
        assertEquals("97\tzhan shuang\n64\tmi", memory.encode())
    }

    @Test
    fun readingAnEntryRefreshesItsLruPosition() {
        val memory = NineKeySegmentationMemory.decode("")
        for (i in 0 until NineKeySegmentationMemory.CAPACITY) {
            memory.lock("code$i", "x")
        }
        // Touch the oldest entry, so the next insertion must evict code1 instead of code0.
        assertEquals("x", memory.initialsFor("code0"))
        memory.lock("overflow", "y")

        assertEquals(NineKeySegmentationMemory.CAPACITY, memory.size())
        assertEquals("x", memory.initialsFor("code0"))
        assertNull(memory.initialsFor("code1"))
        assertEquals("y", memory.initialsFor("overflow"))
    }

    @Test
    fun removeOnlyRemovesTheRequestedCode() {
        val memory = NineKeySegmentationMemory.decode("")
        memory.lock("64", "ni")
        memory.lock("97", "zhan shuang")

        assertEquals(true, memory.remove("64"))
        assertEquals(false, memory.remove("64"))
        assertNull(memory.initialsFor("64"))
        assertEquals("zhan shuang", memory.initialsFor("97"))
    }

    @Test
    fun decodeIgnoresMalformedLines() {
        val decoded = NineKeySegmentationMemory.decode("64\tni\n\nbroken\n97\t")

        assertEquals(1, decoded.size())
        assertEquals("ni", decoded.initialsFor("64"))
        assertNull(decoded.initialsFor("97"))
    }
}
