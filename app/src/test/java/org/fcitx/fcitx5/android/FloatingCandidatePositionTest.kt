// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.candidates.floating.FloatingCandidatePosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FloatingCandidatePositionTest {
    @Test fun keepsCandidateInsideCanvasWhenAnchorIsNegativeOrOffscreen() {
        assertEquals(FloatingCandidatePosition.Point(0f, 0f), FloatingCandidatePosition.calculate(
            horizontal = -40f, bottom = -20f, top = -35f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = false
        ))
        assertEquals(FloatingCandidatePosition.Point(280f, 240f), FloatingCandidatePosition.calculate(
            horizontal = 900f, bottom = 500f, top = 470f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = false
        ))
    }

    @Test fun invalidAnchorsFallBackToVisibleCanvasEdge() {
        assertEquals(FloatingCandidatePosition.Point(0f, 240f), FloatingCandidatePosition.calculate(
            horizontal = Float.NaN, bottom = Float.POSITIVE_INFINITY, top = Float.NaN,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = false
        ))
    }

    @Test fun positionsBelowAndAboveCursorWhenSpaceAllows() {
        assertEquals(FloatingCandidatePosition.Point(100f, 150f), FloatingCandidatePosition.calculate(
            horizontal = 100f, bottom = 150f, top = 130f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = false
        ))
        assertEquals(FloatingCandidatePosition.Point(100f, 190f), FloatingCandidatePosition.calculate(
            horizontal = 100f, bottom = 270f, top = 250f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = false
        ))
    }

    @Test fun retainsRtlHorizontalRuleButClampsItsTranslation() {
        val point = FloatingCandidatePosition.calculate(
            horizontal = 300f, bottom = 100f, top = 80f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = true
        )
        // START gravity places the RTL view at parentWidth - width before translation.
        // -100 keeps its right edge aligned with the x=300 cursor anchor.
        assertEquals(FloatingCandidatePosition.Point(-100f, 100f), point)
        assertEquals(FloatingCandidatePosition.Point(-280f, 100f), FloatingCandidatePosition.calculate(
            horizontal = -500f, bottom = 100f, top = 80f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = true
        ))
        assertEquals(FloatingCandidatePosition.Point(0f, 100f), FloatingCandidatePosition.calculate(
            horizontal = 900f, bottom = 100f, top = 80f,
            parentWidth = 400f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = true
        ))
    }

    @Test fun zeroCanvasDoesNotInventCoordinates() {
        assertNull(FloatingCandidatePosition.calculate(
            horizontal = 100f, bottom = 100f, top = 80f,
            parentWidth = 0f, parentHeight = 300f, width = 120f, height = 60f,
            bottomInset = 0, rtl = false
        ))
    }
}
