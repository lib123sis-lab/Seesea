// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

/** Measure only sustained low-energy regions, never remove voiced frames.
 * All boundaries are in 10 ms blocks at the decoder's 48 kHz sample rate. */
internal object MossProsody {
    private const val BLOCK = 480
    private const val FADE = 96
    private val light = setOf("fr", "pt", "ar", "fa", "el")
    private val breaks = "，,。.!！?？、:：;；…\n—"

    fun firstSeed(language: String, limit: Int): Long = when {
        limit >= 100 -> 70L
        language == "he" || language == "pl" || language == "it" -> 98L
        language == "de" || language == "ko" || language == "ru" -> 86L
        language in light -> 1L
        else -> 2L
    }

    fun retrySeed(language: String, first: Long) = when {
        language == "ar" || language == "he" -> if (first == 98L) 2L else 98L
        first == 1L -> 2L
        else -> 1L
    }

    class Take(val pcm: ShortArray, val longestGap: Int)

    fun smooth(text: String, pcm: ShortArray, peak: Int): Take {
        val threshold = (peak / 110).coerceIn(12, 140)
        val short = text.length <= 36 && text.trim().dropLast(1).none { it in breaks }
        val trigger = if (short) 30 else 56
        val keep = if (short) 15 else 32
        var quiet = 0
        var longest = 0
        var cut = 0
        var offset = 0
        for (block in 0 until pcm.size / BLOCK) {
            val start = block * BLOCK
            var energy = 0L
            for (i in start until start + BLOCK) {
                val x = pcm[i].toInt()
                energy += x * x
            }
            if (energy < threshold.toLong() * threshold * BLOCK) {
                quiet++
                continue
            }
            if (quiet in 1 until block) {
                longest = maxOf(longest, quiet)
                if (quiet > trigger) {
                    // Retain quiet margins around both phonemes. Blend at the
                    // join so the shortened pause cannot introduce a click.
                    val left = start - (quiet - (keep + 1) / 2) * BLOCK
                    val right = start - keep / 2 * BLOCK
                    pcm.copyInto(pcm, offset - cut, offset, left)
                    for (j in 0 until FADE) {
                        val a = left - FADE + j
                        pcm[a - cut] = ((pcm[a] * (FADE - j) + pcm[right - FADE + j] * j) / FADE).toShort()
                    }
                    cut += right - left
                    offset = right
                }
            }
            quiet = 0
        }
        if (cut == 0) return Take(pcm, longest)
        pcm.copyInto(pcm, offset - cut, offset)
        return Take(pcm.copyOf(pcm.size - cut), longest)
    }
}
