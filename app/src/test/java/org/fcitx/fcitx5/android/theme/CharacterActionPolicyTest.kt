// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.theme

import org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy
import org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterActionPolicyTest {
    private fun decide(
        action: Action,
        now: Long,
        current: Action? = null,
        until: Long = 0L,
        played: Map<Action, Long> = emptyMap(),
        motion: Boolean = true,
        reduced: Boolean = false,
        power: Boolean = false
    ) = CharacterActionPolicy.decide(action, now, current, until, played, motion, reduced, power)

    @Test fun toolActionsCarryTheirOwnSheets() {
        // The v2 pack only ships a subset of the tool sequences, so each action names the sheet
        // it wants and the view falls back to the held pose when the character has none.
        assertEquals("handwriting", Action.WRITING.animation)
        assertEquals("translation", Action.TRANSLATING.animation)
        assertEquals("calculator", Action.CALCULATING.animation)
        assertEquals("reading", Action.READING.animation)
        assertEquals("typing", Action.TYPING.animation)
        assertTrue(Action.TRANSLATING.priority > Action.CALCULATING.priority)
        assertTrue(Action.CALCULATING.priority > Action.WRITING.priority)
        assertTrue(Action.WRITING.priority > Action.TYPING.priority)
    }

    @Test fun toolActionDefersToAHigherPriorityOne() {
        val decision = decide(Action.TYPING, 2_000L, Action.SUCCESS, 3_000L)
        assertNull(decision)
    }

    @Test fun idleCharacterAcceptsTheFirstReaction() {
        assertNotNull(decide(Action.SUCCESS, 1_000L))
    }

    @Test fun cooldownDropsAnImmediateRepeat() {
        val played = mapOf(Action.SUCCESS to 1_000L)
        assertNull(decide(Action.SUCCESS, 1_500L, played = played))
        assertNotNull(decide(Action.SUCCESS, 5_000L, played = played))
    }

    @Test fun higherPriorityInterruptsAndLowerPriorityWaits() {
        val current = Action.SUCCESS
        val until = 3_000L
        assertNotNull(decide(Action.CELEBRATION, 1_000L, current, until))
        assertNull(decide(Action.TYPING, 1_000L, current, until))
    }

    @Test fun theSameReactionNeverRestartsItself() {
        assertNull(decide(Action.SUCCESS, 1_000L, Action.SUCCESS, 3_000L))
    }

    @Test fun reduceMotionAndBatterySaverKeepTheStillStance() {
        assertNull(decide(Action.SUCCESS, 1_000L, reduced = true))
        assertNull(decide(Action.SUCCESS, 1_000L, power = true))
        assertNull(decide(Action.SUCCESS, 1_000L, motion = false))
    }

    @Test fun everyActionHasBoundedTiming() {
        for (action in Action.entries) {
            assertTrue(action.name, action.holdMs in 200L..5_000L)
            assertTrue(action.name, action.cooldownMs >= action.holdMs)
        }
    }

    @Test fun successAndFailureAreNotTheSameReaction() {
        assertEquals(Action.SUCCESS.priority < Action.WARNING.priority, true)
        assertTrue(Action.SUCCESS.pose != Action.WARNING.pose)
    }

    @Test fun welcomeHasASessionWindow() {
        assertTrue(CharacterActionPolicy.welcomed(1_000L, Long.MIN_VALUE))
        assertFalse(CharacterActionPolicy.welcomed(2_000L, 1_000L))
        assertTrue(CharacterActionPolicy.welcomed(700_000L, 1_000L))
    }

    @Test fun completedAnimationIsNotTreatedAsPlaying() {
        assertNotNull(decide(Action.TYPING, 5_000L, Action.SUCCESS, 3_000L))
    }
}
