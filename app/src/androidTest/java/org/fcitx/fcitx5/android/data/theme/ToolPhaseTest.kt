// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose
import org.junit.Assert.*
import org.junit.Test

class ToolPhaseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun cancelledOrReplacedWorkCannotRestoreAnEarlierPose() {
        instrumentation.runOnMainSync {
            val view = MascotArtworkView(instrumentation.targetContext).apply { family = 1 }
            view.showPhase(ToolPhase.TRANSLATING)
            assertEquals(Pose.Translation, view.pose)
            view.showPhase(ToolPhase.LISTENING)
            view.showListeningLevel(.9f)
            assertEquals(Pose.Headphones, view.pose)
            view.showPhase(ToolPhase.TRANSCRIBING)
            view.showListeningLevel(.5f)
            assertEquals(Pose.Writing, view.pose)
            view.showPhase(ToolPhase.REWRITING)
            view.showPhase(ToolPhase.READING)
            assertEquals(Pose.Translation, view.pose)
            view.showPhase(null)
            view.showListeningLevel(Float.NaN)
            assertEquals(Pose.Standing, view.pose)
            assertFalse(view.hasOnClickListeners())
        }
    }

    @Test fun leavingInputClearsReactionAndQueuedWork() {
        instrumentation.runOnMainSync {
            val owner = SharedCharacterScenes.openInput()
            try {
                assertTrue(SharedCharacterScenes.playAction(Action.CELEBRATION, true, false, false))
                assertFalse(SharedCharacterScenes.playAction(Action.TYPING, true, false, false))
                assertEquals(Action.CELEBRATION, SharedCharacterScenes.currentAction())
            } finally {
                SharedCharacterScenes.close(owner)
            }
            assertNull(SharedCharacterScenes.currentAction())
        }
    }

    @Test fun translationRailReplacesJustTheIdleMascotAndRestoresItOnExit() {
        instrumentation.runOnMainSync {
            val bars = org.fcitx.fcitx5.android.input.bar.ui.idle.ButtonsBarUi(
                instrumentation.targetContext, PenguinTheme.Light
            )
            bars.rebuild()
            val before = bars.root.indexOfChild(bars.themeButton)
            bars.translating = true
            assertEquals(-1, bars.root.indexOfChild(bars.themeButton))
            bars.translating = false
            assertEquals(before, bars.root.indexOfChild(bars.themeButton))
        }
    }

    @Test fun errorsAndUncertainResultsHaveSeparateFeedback() {
        assertEquals(Action.PUZZLED, ToolPhase.REVIEW.reaction)
        assertEquals(Action.WARNING, ToolPhase.ERROR.reaction)
        assertEquals(Action.SUCCESS, ToolPhase.READY.reaction)
        assertNull(ToolPhase.TRANSLATE_READY.reaction)
        assertNull(ToolPhase.LISTEN_READY.reaction)
    }
}
