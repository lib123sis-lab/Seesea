/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy.EdgeIntent
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardHeightDragPolicyTest {

    private val baseline = 1200

    @Test fun topEdgeLeavesTapsHorizontalSwipesAndLongPressesToTheOriginalControl() {
        fun intent(dx: Float, dy: Float, ms: Long = 60) =
            KeyboardHeightDragPolicy.edgeIntent(dx, dy, 10, ms, 400)
        assertEquals(EdgeIntent.WAIT, intent(1f, -9f))
        assertEquals(EdgeIntent.PASS, intent(-70f, 14f))
        assertEquals(EdgeIntent.PASS, intent(14f, -14f))
        assertEquals(EdgeIntent.PASS, intent(0f, -50f, 400))
        assertEquals(EdgeIntent.PASS, intent(Float.NaN, -30f))
        assertEquals(EdgeIntent.RESIZE, intent(2f, 12f))
        assertEquals(EdgeIntent.RESIZE, intent(-5f, -25f))
    }

    @Test
    fun glassGripStraddlesSeamWithoutAnExtraRowEvenAtFractionalDensities() {
        for (hit in listOf(10, 15, 26, 30, 35)) {
            val top = KeyboardHeightDragPolicy.stripTopPx(true, hit)
            assertEquals(0, KeyboardHeightDragPolicy.stripHeightPx(true, hit))
            assertTrue(kotlin.math.abs((hit + top) + top) <= 1)
            assertEquals(hit, KeyboardHeightDragPolicy.stripHeightPx(false, hit))
            assertEquals(0, KeyboardHeightDragPolicy.stripTopPx(false, hit))
        }
    }

    @Test
    fun bandIsOrderedAndHoldsTheDefault() {
        assertTrue(KeyboardHeightDragPolicy.MIN_RATIO < KeyboardHeightDragPolicy.DEFAULT_RATIO)
        assertTrue(KeyboardHeightDragPolicy.DEFAULT_RATIO < KeyboardHeightDragPolicy.MAX_RATIO)
        assertEquals(1f, KeyboardHeightDragPolicy.sanitize(KeyboardHeightDragPolicy.DEFAULT_RATIO), 0f)
    }

    @Test
    fun draggingDownShrinksAndDraggingUpGrowsTheKeyboard() {
        // Finger down by 10% of the baseline height: the keyboard loses exactly that much.
        assertEquals(
            0.9f,
            KeyboardHeightDragPolicy.ratioAfterDrag(1f, dragPx = 0.1f * baseline, baselineHeightPx = baseline),
            0.0001f
        )
        assertEquals(
            1.2f,
            KeyboardHeightDragPolicy.ratioAfterDrag(1f, dragPx = -0.2f * baseline, baselineHeightPx = baseline),
            0.0001f
        )
        // Drag back to the starting point: the original height again, not one slop away from it.
        assertEquals(1f, KeyboardHeightDragPolicy.ratioAfterDrag(1f, dragPx = 0f, baselineHeightPx = baseline), 0f)
    }

    @Test
    fun fingerTravelAndEdgeTravelAreTheSamePixelCount() {
        val start = KeyboardHeightDragPolicy.sanitize(1.1f)
        for (drag in intArrayOf(-200, -37, -1, 1, 37, 200)) {
            val ratio = KeyboardHeightDragPolicy.ratioAfterDrag(start, drag.toFloat(), baseline)
            val height = KeyboardHeightDragPolicy.heightPx(baseline, ratio, 1, Int.MAX_VALUE)
            assertEquals(
                "dragging $drag px must move the edge by $drag px",
                KeyboardHeightDragPolicy.heightPx(baseline, start, 1, Int.MAX_VALUE) - drag,
                height
            )
        }
    }

    @Test
    fun dragStopsAtTheBandEdges() {
        assertEquals(
            KeyboardHeightDragPolicy.MIN_RATIO,
            KeyboardHeightDragPolicy.ratioAfterDrag(1f, dragPx = 100_000f, baselineHeightPx = baseline),
            0f
        )
        assertEquals(
            KeyboardHeightDragPolicy.MAX_RATIO,
            KeyboardHeightDragPolicy.ratioAfterDrag(1f, dragPx = -100_000f, baselineHeightPx = baseline),
            0f
        )
        // A drag that starts outside the band is pulled back into it before it is applied.
        assertEquals(
            KeyboardHeightDragPolicy.MAX_RATIO,
            KeyboardHeightDragPolicy.ratioAfterDrag(99f, dragPx = 0f, baselineHeightPx = baseline),
            0f
        )
    }

    @Test
    fun corruptRatiosFallBackToTheDefaultInsteadOfAnEdge() {
        for (bad in floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -2f)) {
            assertEquals(
                "$bad must not become a keyboard height",
                KeyboardHeightDragPolicy.DEFAULT_RATIO,
                KeyboardHeightDragPolicy.sanitize(bad),
                0f
            )
        }
    }

    @Test
    fun finiteRatiosAreClampedIntoTheBand() {
        assertEquals(KeyboardHeightDragPolicy.MIN_RATIO, KeyboardHeightDragPolicy.sanitize(0.2f), 0f)
        assertEquals(KeyboardHeightDragPolicy.MAX_RATIO, KeyboardHeightDragPolicy.sanitize(3.5f), 0f)
        assertEquals(0.75f, KeyboardHeightDragPolicy.sanitize(0.75f), 0f)
    }

    @Test
    fun aDragWithoutABaselineChangesNothing() {
        assertEquals(
            KeyboardHeightDragPolicy.DEFAULT_RATIO,
            KeyboardHeightDragPolicy.ratioAfterDrag(KeyboardHeightDragPolicy.DEFAULT_RATIO, 500f, 0),
            0f
        )
        assertEquals(0, KeyboardHeightDragPolicy.heightPx(0, 1.3f, 10, 100))
    }

    @Test
    fun heightIsScaledThenClampedToTheCallerBounds() {
        assertEquals(1500, KeyboardHeightDragPolicy.heightPx(baseline, 1.25f, 1, Int.MAX_VALUE))
        assertEquals(720, KeyboardHeightDragPolicy.heightPx(baseline, KeyboardHeightDragPolicy.MIN_RATIO, 1, Int.MAX_VALUE))
        assertEquals(1560, KeyboardHeightDragPolicy.heightPx(baseline, KeyboardHeightDragPolicy.MAX_RATIO, 1, Int.MAX_VALUE))
        // The host-window bound wins over the multiplier.
        assertEquals(900, KeyboardHeightDragPolicy.heightPx(baseline, 1.3f, 300, 900))
        assertEquals(800, KeyboardHeightDragPolicy.heightPx(baseline, 0.6f, 800, 900))
    }

    @Test
    fun releasedDragSnapsToWholePercentSteps() {
        assertEquals(1.05f, KeyboardHeightDragPolicy.quantizeForCommit(1.0468f), 0.0001f)
        assertEquals(0.97f, KeyboardHeightDragPolicy.quantizeForCommit(0.9661f), 0.0001f)
        // The range bounds win over the rounding.
        assertEquals(
            KeyboardHeightDragPolicy.MAX_RATIO,
            KeyboardHeightDragPolicy.quantizeForCommit(5f),
            0.0001f
        )
        // sanitize() reads a non-positive ratio as "never dragged" and falls back to the default.
        assertEquals(
            KeyboardHeightDragPolicy.DEFAULT_RATIO,
            KeyboardHeightDragPolicy.quantizeForCommit(0f),
            0.0001f
        )
        // A committed value is already a step, so committing twice changes nothing.
        val once = KeyboardHeightDragPolicy.quantizeForCommit(1.1234f)
        assertEquals(once, KeyboardHeightDragPolicy.quantizeForCommit(once), 0.0001f)
    }

    @Test
    fun accessibilityStepsAreFiveWholePercentAndStayInBand() {
        assertEquals(1.05f, KeyboardHeightDragPolicy.stepRatio(1f, 1), 0.0001f)
        assertEquals(0.95f, KeyboardHeightDragPolicy.stepRatio(1f, -1), 0.0001f)
        // Two steps from a non-round value still land on whole percents.
        assertEquals(1.13f, KeyboardHeightDragPolicy.stepRatio(1.03f, 2), 0.0001f)
        // The band wins over the step.
        assertEquals(1.3f, KeyboardHeightDragPolicy.stepRatio(1.3f, 1), 0.0001f)
        assertEquals(0.6f, KeyboardHeightDragPolicy.stepRatio(0.6f, -1), 0.0001f)
        // A corrupt stored value is read as "never dragged", then stepped.
        assertEquals(1.05f, KeyboardHeightDragPolicy.stepRatio(0f, 1), 0.0001f)
    }

    @Test
    fun reversedBoundsStillProduceAUsableHeight() {
        assertEquals(900, KeyboardHeightDragPolicy.heightPx(baseline, 1.3f, 900, 300))
        assertEquals(800, KeyboardHeightDragPolicy.heightPx(baseline, 0.6f, 900, 800))
    }
}
