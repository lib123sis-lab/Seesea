// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.theme

import org.fcitx.fcitx5.android.data.theme.CharacterMotionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterMotionPolicyTest {
    @Test fun successAndFailurePlayDifferentGestures() {
        val success = CharacterMotionPolicy.sequence(CharacterMotionPolicy.SUCCESS, sleeping = false)
        val failure = CharacterMotionPolicy.sequence(CharacterMotionPolicy.FAILURE, sleeping = false)
        assertNotEquals(success, failure)
        assertEquals(listOf("Waving", "Standing", "Waving"), success.map { it.pose })
        assertEquals(listOf("Blink", "Standing", "Blink"), failure.map { it.pose })
    }

    @Test fun everyGestureEndsWithinTwoSecondsSoTheBarNeverFeelsStuck() {
        for (feedback in listOf(CharacterMotionPolicy.SUCCESS, CharacterMotionPolicy.FAILURE,
            "TYPE", "WRITE", "HEADPHONES", "UNKNOWN")) {
            val total = CharacterMotionPolicy.sequence(feedback, sleeping = false).sumOf { it.holdMs }
            assertTrue("$feedback took $total ms", total in 1..2000)
        }
    }

    @Test fun sleepingOnlyBlinks() {
        for (feedback in listOf(CharacterMotionPolicy.SUCCESS, CharacterMotionPolicy.FAILURE)) {
            val steps = CharacterMotionPolicy.sequence(feedback, sleeping = true)
            assertEquals(listOf("Blink"), steps.map { it.pose })
        }
    }

    @Test fun posesAreRealAtlasNames() {
        val known = setOf("Standing", "Waving", "Typing", "Writing", "Translation", "Headphones", "Sleeping", "Blink")
        for (feedback in listOf(CharacterMotionPolicy.SUCCESS, CharacterMotionPolicy.FAILURE,
            "TYPE", "WRITE", "HEADPHONES", "UNKNOWN")) {
            for (step in CharacterMotionPolicy.sequence(feedback, sleeping = false)) {
                assertTrue("${step.pose} is not in the atlas", step.pose in known)
            }
        }
    }
    @Test fun adjacentStepsAlwaysSwapThePoseSoTheBlendIsVisible() {
        for (feedback in listOf(CharacterMotionPolicy.SUCCESS, CharacterMotionPolicy.FAILURE, "TYPE", "WRITE")) {
            val steps = CharacterMotionPolicy.sequence(feedback, sleeping = false)
            steps.zipWithNext().forEach { (a, b) ->
                assertNotEquals(a.pose, b.pose)
            }
        }
    }


    @Test
    fun heldPosesBreatheWithinTwoPercent() {
        val scales = (0L..2400L step 200L).map {
            CharacterMotionPolicy.breathScale(it)
        }
        assertTrue(scales.all { it in 0.985f..1.015f })
        assertTrue(scales.distinct().size > 5)
        assertEquals(1f, CharacterMotionPolicy.breathScale(0L), 0.002f)
    }
}
