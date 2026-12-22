// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Single decoder thread. VAD in OfflineRecorder controls when the recording ends. */
internal class QwenAudioWindow(private val decode: (FloatArray) -> String) {
    private val samples = FloatArray(12 * RATE)
    private var size = 0
    private var quiet = 0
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
                if (kotlin.math.abs(value) > 128) {
                    voiced = true
                    quiet = 0
                } else quiet++
            }
            offset += n
            if (size == samples.size || (size >= RATE * 4 && quiet >= RATE / 3)) {
                committed += finish()
            } else if (allowPreview && voiced && size >= nextPreview) {
                val start = System.nanoTime()
                preview = decode(samples.copyOf(size))
                decodedSize = size
                // A slow device should spend its time finalizing speech, not replaying previews.
                val seconds = ((System.nanoTime() - start) / 1_000_000_000L).coerceIn(0, 10).toInt()
                nextPreview = size + RATE * (2 + 2 * seconds)
            }
        }
        return committed.isNotBlank()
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

    private companion object { const val RATE = 16_000 }
}
