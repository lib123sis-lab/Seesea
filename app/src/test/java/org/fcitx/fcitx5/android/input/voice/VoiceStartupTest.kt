// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class VoiceStartupTest {
    @org.junit.Test fun preloadCannotStealOrReplaceTheActiveRecognizer() {
        val slot = IdleSlot<String>()
        val first = requireNotNull(slot.epochIfEmpty())
        check(slot.offer(first, "model"))
        check(slot.epochIfEmpty() == null)
        val (live, cached) = slot.claim()
        check(cached == "model")
        check(!slot.offer(first, "late"))
        check(slot.offer(live, "recycled"))
        check(slot.expire(first) == null)
        check(slot.claim().second == "recycled")
    }

    @Test fun budgetsRespectPressureAndRecentUse() {
        assertEquals(0L, VoiceStartup.retention(16000, 5000, true, true))
        assertEquals(0L, VoiceStartup.retention(16000, 1800, false, true))
        assertEquals(180000L, VoiceStartup.retention(15000, 5000, false, false))
        assertEquals(240000L, VoiceStartup.retention(15000, 5000, false, true))
        assertEquals(120000L, VoiceStartup.retention(11500, 3500, false, false))
        assertEquals(60000L, VoiceStartup.retention(7500, 2700, false, false))
        assertEquals(20000L, VoiceStartup.retention(5700, 2500, false, false))
        assertEquals(2, VoiceStartup.threads(8,true))
        assertEquals(4, VoiceStartup.threads(8,false))
    }

    @Test fun cancelledStartupUnblocksWorker() {
        val gate = PendingVoiceDecoder()
        val result = FutureTask { runCatching { gate.awaitReady() }.exceptionOrNull() }
        Thread(result).start()
        gate.cancelWait()
        assertTrue(result.get(2, TimeUnit.SECONDS) is IOException)
    }

    @Test fun stopBeforeReadyKeepsFirstAndLastPacket() {
        val gate = PendingVoiceDecoder()
        val queue = VoicePacketQueue(1202)
        val result = FutureTask {
            while (true) {
                val p = queue.take()
                if (p.isEmpty()) break
                gate.acceptWaveForm(p, p.size)
            }
            gate.finalResult
        }
        Thread(result).start()
        repeat(1200) { queue.offer(shortArrayOf(it.toShort())) }
        queue.offer(shortArrayOf())
        val fake = object : OfflineVoiceDecoder {
            var packets = 0
            override fun acceptWaveForm(samples: ShortArray, count: Int): Boolean {
                check(packets++ == samples.first().toInt())
                return false
            }
            override val result = ""
            override val partialResult = ""
            override val finalResult get() = packets.toString()
            override fun close() {}
        }
        assertTrue(gate.attach(fake))
        assertFalse(gate.attach(fake))
        assertEquals("1200", result.get(2, TimeUnit.SECONDS))
        assertEquals(0, queue.droppedPackets)
        gate.close()
    }
}
