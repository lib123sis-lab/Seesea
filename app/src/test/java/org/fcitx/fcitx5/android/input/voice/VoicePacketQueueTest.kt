/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class VoicePacketQueueTest {
    private fun packet(value: Short) = shortArrayOf(value)

    @Test
    fun keepsAllPacketsUntilCapacity() {
        val queue = VoicePacketQueue(3)
        assertTrue(queue.offer(packet(1)))
        assertTrue(queue.offer(packet(2)))
        assertTrue(queue.offer(packet(3)))

        assertEquals(0, queue.droppedPackets)
        assertEquals(3, queue.size)
    }

    @Test
    fun fullQueueDropsOldestAndKeepsNewest() {
        val queue = VoicePacketQueue(3)
        (1..3).forEach { queue.offer(packet(it.toShort())) }
        queue.offer(packet(4))

        assertEquals(1, queue.droppedPackets)
        assertEquals(3, queue.size)
        assertArrayEquals(packet(2), queue.take())
        assertArrayEquals(packet(3), queue.take())
        assertArrayEquals(packet(4), queue.take())
    }

    @Test
    fun repeatedOverflowCountsEveryDroppedPacket() {
        val queue = VoicePacketQueue(2)
        (1..5).forEach { queue.offer(packet(it.toShort())) }

        assertEquals(3, queue.droppedPackets)
        assertEquals(2, queue.size)
        assertArrayEquals(packet(4), queue.take())
        assertArrayEquals(packet(5), queue.take())
    }

    @Test
    fun timedOfferDropsOldestInsteadOfFailing() {
        val queue = VoicePacketQueue(1)
        queue.offer(packet(1))

        assertTrue(queue.offer(packet(2), 10, TimeUnit.MILLISECONDS))
        assertEquals(1, queue.droppedPackets)
        assertArrayEquals(packet(2), queue.take())
    }

    @Test
    fun clearResetsContentButKeepsDiagnosticCounter() {
        val queue = VoicePacketQueue(1)
        queue.offer(packet(1))
        queue.offer(packet(2))
        queue.clear()

        assertEquals(0, queue.size)
        assertEquals(1, queue.droppedPackets)
    }
}
