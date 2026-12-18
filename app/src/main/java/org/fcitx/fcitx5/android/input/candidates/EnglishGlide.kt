// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import kotlin.math.abs
import kotlin.math.hypot
import org.fcitx.fcitx5.android.input.candidates.SwipeDecoder.Key

/** Compare paths at equal distances along the curve, independent of finger speed.
 * Only words with the actual first and last keys are considered. */
internal object EnglishGlide {
    private const val STEPS = 24

    fun decode(points: List<Pair<Float, Float>>, keys: List<Key>, words: List<String>): String? {
        if (words.isEmpty() || keys.isEmpty() || points.size !in 4..256) return null
        val width = 2f * keys.first().halfWidth
        if (width <= 0 || points.maxOf { it.first } - points.minOf { it.first } < width * 1.65f) return null
        val trace = SwipeDecoder.lettersFor(points, keys)
        if (trace.length < 3) return null
        val byLetter = keys.associateBy { it.letter }
        val x = FloatArray(maxOf(points.size, 20))
        val y = FloatArray(x.size)
        val distance = FloatArray(x.size)
        fun sample(count: Int, out: FloatArray): Float {
            for (i in 1 until count) {
                distance[i] = distance[i-1] + hypot(x[i]-x[i-1], y[i]-y[i-1])
            }
            val length = distance[count-1]
            var i = 1
            for (step in 0..STEPS) {
                val at = length * step / STEPS
                while (i < count-1 && distance[i] < at) i++
                val fraction = (at-distance[i-1]) / (distance[i]-distance[i-1]).coerceAtLeast(.001f)
                out[2*step] = x[i-1] + fraction * (x[i]-x[i-1])
                out[2*step+1] = y[i-1] + fraction * (y[i]-y[i-1])
            }
            return length
        }
        points.forEachIndexed { i, point -> x[i] = point.first; y[i] = point.second }
        val actual = FloatArray(2*(STEPS+1))
        val expected = FloatArray(actual.size)
        val length = sample(points.size, actual)
        if (length < 2.2f*width) return null
        var best = Float.MAX_VALUE
        var second = Float.MAX_VALUE
        var match: String? = null
        outer@ for (word in words) {
            if (word.length !in 3..20 || word.first() != trace.first() || word.last() != trace.last()) continue
            for (i in word.indices) {
                val key = byLetter[word[i]] ?: continue@outer
                x[i] = key.cx
                y[i] = key.cy
            }
            val delta = abs(sample(word.length, expected)-length)
            if (delta > length*.35f + width) continue
            var error = 0f
            for (i in actual.indices) {
                val d = actual[i]-expected[i]
                error += d*d
            }
            val score = error / ((STEPS+1)*width*width) + .025f*delta/width
            if (score < best) {
                second = best
                best = score
                match = word
            } else if (word != match && score < second) second = score
        }
        return match?.takeIf { best <= .30f && second-best >= .025f }
    }
}
