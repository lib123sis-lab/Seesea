// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionConfidence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G6 纠错置信度门控单测：三档映射、阈值边界、默认不自动替换。
 */
class CorrectionConfidenceTest {

    @Test
    fun sameToneMapsToFullConfidence() {
        assertEquals(1.0, CorrectionConfidence.of(CorrectionConfidence.Match.SAME_TONE), 0.0)
    }

    @Test
    fun lostToneMapsToEightTenths() {
        assertEquals(0.8, CorrectionConfidence.of(CorrectionConfidence.Match.LOST_TONE), 0.0)
    }

    @Test
    fun nearSoundMapsToHalf() {
        assertEquals(0.5, CorrectionConfidence.of(CorrectionConfidence.Match.NEAR_SOUND), 0.0)
    }

    @Test
    fun thresholdIsInclusiveAtNineTenths() {
        assertEquals(0.9, CorrectionConfidence.DEFAULT_THRESHOLD, 0.0)
        assertTrue(CorrectionConfidence.shouldReplace(0.9))
        // 0.89 差一点点，也绝对不能替换。
        assertFalse(CorrectionConfidence.shouldReplace(0.89))
    }

    @Test
    fun defaultOnlySameToneMayReplace() {
        // 默认阈值 0.9：同音节可以替换，同音不同调/模糊音只提示。
        assertTrue(CorrectionConfidence.shouldReplace(CorrectionConfidence.of(CorrectionConfidence.Match.SAME_TONE)))
        assertFalse(CorrectionConfidence.shouldReplace(CorrectionConfidence.of(CorrectionConfidence.Match.LOST_TONE)))
        assertFalse(CorrectionConfidence.shouldReplace(CorrectionConfidence.of(CorrectionConfidence.Match.NEAR_SOUND)))
    }

    @Test
    fun customThresholdControlsTheGate() {
        assertTrue(CorrectionConfidence.shouldReplace(0.5, threshold = 0.5))
        assertFalse(CorrectionConfidence.shouldReplace(0.8, threshold = 0.85))
    }
}
