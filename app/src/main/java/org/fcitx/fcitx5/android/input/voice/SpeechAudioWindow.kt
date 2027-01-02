// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Single decoder thread. VAD in OfflineRecorder controls when the recording ends. */
internal class SpeechAudioWindow(private val decode: (FloatArray) -> String) {
    // Keep three seconds of look-ahead for long sentences. Short utterances still finish
    // immediately on stop, without a second recognition pass over the last few frames.
    private val samples = FloatArray(15 * RATE)
    private var size = 0
    private var quiet = 0
    private var zeros = 0
    private var breakAt = 0
    private var peak = 0
    private var voiced = false
    private var nextPreview = RATE * 4 / 5
    private var decodedSize = -1
    var preview = ""
        private set
    var committed = ""
        private set

    fun append(packet: ShortArray, count: Int, allowPreview: Boolean = true): Boolean {
        require(count in 0..packet.size)
        var offset = 0
        committed = ""
        while (offset < count) {
            val n = minOf(count - offset, samples.size - size)
            for (i in 0 until n) {
                val value = packet[offset + i].toInt()
                samples[size++] = value / 32768f
                observe(value)
                // Near the 12 s split, take a clean digital gap even if it straddles
                // packets. Keep 100 ms on each side. A soft voice is not a gap.
                if (zeros == DIGITAL_GAP) {
                    val start = size - DIGITAL_GAP
                    when {
                        // Do not feed seconds of leading silence to the decoder. Retain
                        // pre-roll, and never trim even a low voice before this gap.
                        start >= RATE && peak <= 2 * SILENT_PEAK -> commitPrefix(size - RATE / 20)
                        voiced && start >= TARGET - RATE -> commitPrefix(start + DIGITAL_GAP / 2)
                        voiced && start >= 4 * RATE && size <= TARGET - 4 * RATE ->
                            breakAt = start + DIGITAL_GAP / 2
                    }
                }
                // Before the 15 s cap, prefer two substantial phrases over a forced cut.
                if (size == TARGET && breakAt != 0) commitPrefix(breakAt)
            }
            offset += n
            if (size >= RATE * 4 && quiet >= RATE / 3) {
                committed += finish()
            } else if (size == samples.size) {
                commitPrefix()
            } else if (allowPreview && voiced && size >= nextPreview && size <= samples.size - RATE) {
                val start = System.nanoTime()
                preview = decode(samples.copyOf(size))
                decodedSize = size
                // A slow device should spend its time finalizing speech, not replaying previews.
                val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceIn(0L, 10_000L)
                // Continue updating beyond 12s while the decoder is keeping up.
                // Avoid a late partial just before the mandatory split at 15s.
                nextPreview = size + maxOf(2 * RATE, (elapsedMs * 2 * RATE / 1000).toInt())
            }
        }
        return committed.isNotBlank()
    }

    private fun observe(value: Int) {
        zeros = if (value == 0) zeros + 1 else 0
        val level = kotlin.math.abs(value)
        if (level > peak) peak = level
        if (level > VOICE_PEAK) voiced = true
        // Low-volume speech and room tone can both stay below VOICE_PEAK for 333 ms.
        // Only near-digital silence can safely close a short chunk ahead of the VAD.
        quiet = if (level <= SILENT_PEAK) quiet + 1 else 0
    }

    // Only split once there is enough audio on BOTH sides. Decoding isolated noise after
    // an arbitrary 12 s boundary can produce extra words, even in another language.
    private fun commitPrefix(cut: Int = pauseBoundary()) {
        if (voiced && hasSpeechBefore(cut)) {
            committed += if (decodedSize == cut) preview else decode(samples.copyOf(cut))
        }
        val remaining = size - cut
        samples.copyInto(samples, 0, cut, size)
        samples.fill(0f, remaining, size)
        size = remaining
        quiet = 0
        zeros = 0
        breakAt = 0
        peak = 0
        voiced = false
        for (i in 0 until size) observe((samples[i] * 32768f).toInt())
        preview = ""
        decodedSize = -1
        nextPreview = size + RATE
    }

    private fun hasSpeechBefore(cut: Int): Boolean {
        for (i in 0 until cut) if (kotlin.math.abs(samples[i]) > VOICE_PEAK / 32768f) return true
        return false
    }

    // Measure 120 ms windows at a 10 ms stride. A relative threshold works at different
    // microphone gains. With continuous speech prefer the original bounded decode size.
    private fun pauseBoundary(): Int {
        val begin = TARGET - RATE
        val end = TARGET + RATE * 3 / 2
        val frame = RATE / 100
        val window = frame * 12
        var energy = 0.0
        var total = 0.0
        var best = Double.POSITIVE_INFINITY
        var cut = TARGET
        for (i in begin until end) {
            val square = (samples[i] * samples[i]).toDouble()
            total += square
            energy += square
            if (i >= begin + window) energy -= (samples[i - window] * samples[i - window]).toDouble()
            val count = i + 1 - begin
            if (count < window || count % frame != 0) continue
            val center = i + 1 - window / 2
            if (energy < best || (energy == best && kotlin.math.abs(center - TARGET) < kotlin.math.abs(cut - TARGET))) {
                best = energy
                cut = center
            }
        }
        return if (best * (end - begin) < total * window * 0.05) cut else TARGET
    }

    fun finish(): String = try {
        when {
            !voiced -> ""
            decodedSize == size -> preview
            else -> decode(samples.copyOf(size))
        }
    } finally {
        samples.fill(0f, 0, size)
        size = 0
        quiet = 0
        zeros = 0
        breakAt = 0
        peak = 0
        voiced = false
        decodedSize = -1
        nextPreview = RATE * 2
        preview = ""
    }

    fun clear() {
        voiced = false
        finish()
        committed = ""
    }

    private companion object {
        const val RATE = 16_000
        const val DIGITAL_GAP = RATE / 5
        const val TARGET = 12 * RATE
        const val VOICE_PEAK = 128
        const val SILENT_PEAK = 8
    }
}
