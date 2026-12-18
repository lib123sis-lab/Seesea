// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.theme.MascotMotionPolicy
import org.fcitx.fcitx5.android.input.keyboard.RepeatPulse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.fcitx.fcitx5.android.data.theme.ToolPhase

class VisualFeedbackTest {
    @Test fun repeatedDeletionKeepsFirstPulseAndBoundsMotorFrequency() {
        val pulse = RepeatPulse()
        assertEquals(listOf(0L, 70L, 140L, 950L), listOf(0L, 10L, 69L, 70L, 100L, 140L, 950L).filter(pulse::allow))
    }

    @Test fun tinyCharacterCellsKeepFeetAndHeadWithinPadding() {
        assertEquals(5f, MascotMotionPolicy.fitTop(-8f, 5, 24f, 22f), 0f)
        assertEquals(7f, MascotMotionPolicy.fitTop(12f, 5, 24f, 22f), 0f)
        assertEquals(6f, MascotMotionPolicy.fitTop(6f, 5, 24f, 22f), 0f)
    }

    @Test fun resumeRestoresActiveToolsWithoutReplayingConfirmations() {
        assertEquals(ToolPhase.LISTENING.reaction, ToolPhase.LISTENING.resumeReaction)
        assertEquals(ToolPhase.TRANSLATING.reaction, ToolPhase.TRANSLATING.resumeReaction)
        assertEquals(null, ToolPhase.READY.resumeReaction)
        assertEquals(null, ToolPhase.ERROR.resumeReaction)
    }

    @Test fun poseChangeIsSymmetricAndBounded() {
        assertEquals(0f, MascotMotionPolicy.blend(-1f), 0f)
        assertEquals(1f, MascotMotionPolicy.blend(2f), 0f)
        for (frame in 0..100) {
            val t = frame / 100f
            assertEquals(1f, MascotMotionPolicy.blend(t) + MascotMotionPolicy.blend(1f - t), 0.00001f)
        }
    }
}
