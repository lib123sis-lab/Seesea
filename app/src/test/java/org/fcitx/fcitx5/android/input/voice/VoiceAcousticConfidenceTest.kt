// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ln

class VoiceAcousticConfidenceTest {
    @Test fun absentAndInvalidSamplesAreUnknown() {
        for (values in listOf(floatArrayOf(), floatArrayOf(0f, 0f),
            floatArrayOf(1.1f), floatArrayOf(Float.NaN), floatArrayOf(Float.POSITIVE_INFINITY))) {
            assertNull(VoiceAcousticConfidence.meanFromLogProbabilities(1, values))
        }
    }
    @Test fun logScoresBecomeProbabilitiesBeforeAveraging() {
        assertEquals(0.625, VoiceAcousticConfidence.meanFromLogProbabilities(2, floatArrayOf(0f, ln(0.25).toFloat()))!!, 0.00001)
        assertEquals(1.0, VoiceAcousticConfidence.meanFromLogProbabilities(2, floatArrayOf(0f, 0f))!!, 0.0)
        assertTrue(VoiceAcousticConfidence.usable(0.5f))
        for (value in listOf(0f, -0.1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(VoiceAcousticConfidence.usable(value))
        }
    }
}
