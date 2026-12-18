// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import kotlin.math.exp

/** Unknown or invalid acoustic evidence is never converted to a low confidence. */
internal object VoiceAcousticConfidence {
    /** Sherpa's streaming transducer returns the emitted tokens' log-softmax scores in ysProbs. */
    fun meanFromLogProbabilities(tokenCount: Int, scores: FloatArray): Double? {
        if (tokenCount <= 0 || tokenCount != scores.size || scores.any { !it.isFinite() || it > 0f }) return null
        val mean = scores.sumOf { exp(it.toDouble()) } / tokenCount
        return mean.takeIf { it > 0.0 }
    }

    fun usable(value: Float): Boolean = value.isFinite() && value > 0f && value <= 1f
}
