/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bounded PCM packet queue that favors the newest audio when the decoder falls behind.
 *
 * A slow native decoder must not turn a full queue into a recording failure: dropping the oldest
 * packet keeps the live edge of the capture and lets endpointing/finalization continue. The
 * dropped counter is diagnostic only and never feeds back into recognition.
 */
internal class VoicePacketQueue(private val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val queue = ArrayBlockingQueue<ShortArray>(capacity)
    private val dropped = AtomicInteger()

    val droppedPackets: Int
        get() = dropped.get()

    val size: Int
        get() = queue.size

    /** Inserts [packet], dropping the oldest packet if the queue is full. */
    fun offer(packet: ShortArray): Boolean {
        if (queue.offer(packet)) return true
        if (queue.poll() != null) dropped.incrementAndGet()
        return queue.offer(packet)
    }

    /**
     * Waits up to [timeout] for space, then applies the same drop-oldest policy.
     * Used for the end-of-stream marker so finalization cannot wait forever.
     */
    fun offer(packet: ShortArray, timeout: Long, unit: TimeUnit): Boolean {
        if (queue.offer(packet, timeout, unit)) return true
        if (queue.poll() != null) dropped.incrementAndGet()
        return queue.offer(packet)
    }

    fun take(): ShortArray = queue.take()

    fun clear() {
        while (true) (queue.poll() ?: return).fill(0)
    }
}
