package org.fcitx.fcitx5.android.input.voice

import kotlin.math.sqrt

/** Recorder-side PCM energy and delivery cadence, independent of decoder latency. */
internal class VoiceLevelMeter {
    private var lastAt: Long? = null
    fun sample(samples: ShortArray, count: Int, now: Long): Float? {
        if (count <= 0 || count > samples.size) return null
        val previous = lastAt
        if (previous != null && now >= previous && now - previous < 80L) return null
        lastAt = now
        var energy = 0.0
        for (i in 0 until count) {
            val sample = samples[i] / 32768.0
            energy += sample * sample
        }
        return (sqrt(energy / count) * 6.0).toFloat().coerceIn(0f, 1f)
    }
}

/** A quiet input still moves the wave, but digital silence lets the frame loop stop. */
internal object VoiceEnvelope {
    fun next(previous: Float, raw: Float): Float {
        val target = if (!raw.isFinite() || raw < .006f) 0f else kotlin.math.sqrt(raw.coerceAtMost(1f))
        val level = previous + (target - previous) * if (target > previous) .48f else .26f
        return if (level < .005f) 0f else level
    }
}
