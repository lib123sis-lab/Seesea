// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.data.keyboard.OneHandLayout
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OneHandLayoutTest {
    @Test fun defaultIsThreeQuartersOfEachAxisInAllThreePositions() {
        for (width in listOf(320, 411, 720, 1080, 1216, 2400)) {
            val layout = OneHandLayout.of()
            val drawnWidth = layout.layoutWidth(width) * layout.height
            assertEquals(width * .75f, drawnWidth, .001f)
            assertEquals(768f, 1024f * layout.height, .001f)
            assertEquals(0f, layout.left(width, drawnWidth, Side.LEFT), .001f)
            assertEquals(width * .125f, layout.left(width, drawnWidth, Side.CENTER), .001f)
            assertEquals(width * .25f, layout.left(width, drawnWidth, Side.RIGHT), .001f)
        }
    }

    @Test fun onlyMissingDimensionsUseTheNewDefault() {
        assertEquals(OneHandLayout.of(.5f, .75f), OneHandLayout.of(width = .5f))
        assertEquals(OneHandLayout.of(.75f, .6f), OneHandLayout.of(height = .6f))
        val saved = OneHandLayout.of(.5f, .5f)
        assertEquals(.5f, saved.width, 0f)
        assertEquals(.5f, saved.height, 0f)
    }

    @Test fun edgesAndCornersRespectTheDockAndDoNotStretchGlyphs() {
        val base = OneHandLayout.of(.5f, .5f)
        val left = base.resize(Side.LEFT, 2, 100f, -10f, 1000, 800)
        assertEquals(OneHandLayout.of(.6f, .5f), left)
        assertEquals(left, base.resize(Side.RIGHT, 1, -100f, -10f, 1000, 800))
        assertEquals(left, base.resize(Side.CENTER, 1, -50f, 0f, 1000, 800))
        assertEquals(left, base.resize(Side.CENTER, 2, 50f, 0f, 1000, 800))
        assertEquals(1200, left.layoutWidth(1000))
        val taller = base.resize(Side.LEFT, 4, 50f, -100f, 1000, 800)
        assertEquals(OneHandLayout.of(.5f, .625f), taller)
        assertEquals(taller, base.resize(Side.LEFT, 8, 0f, 100f, 1000, 800))
        assertEquals(800, taller.layoutWidth(1000))
        val corner = base.resize(Side.RIGHT, 1 or 4, -100f, -100f, 1000, 800)
        assertEquals(OneHandLayout.of(.6f, .625f), corner)
        assertEquals(600f, corner.layoutWidth(1000) * corner.height, .5f)
    }

    @Test fun extremeDragsKeepToolbarReachableWithoutChangingTheOtherAxis() {
        for (viewport in listOf(240, 320, 412, 600, 1440)) {
            val base = OneHandLayout.of()
            assertEquals(base, base.fit(viewport, 280))
            val narrow = OneHandLayout.of(.4f, 1f)
            val side = narrow.fit(viewport, 280, keepHeight = true)
            val top = narrow.fit(viewport, 280)
            assertEquals(narrow.height, side.height, 0f)
            assertEquals(narrow.width, top.width, 0f)
            for (result in listOf(side, top)) {
                assertTrue(result.layoutWidth(viewport) >= minOf(280, viewport))
            }
        }
    }

    @Test fun badSettingsAndWindowChangesCannotMoveThePanelOffscreen() {
        val base = OneHandLayout.of()
        assertEquals(base, OneHandLayout.of(Float.NaN, Float.POSITIVE_INFINITY))
        assertEquals(base, base.resize(Side.LEFT, 6, 60f, 30f, 0, 0))
        for (side in Side.entries) for (x in listOf(-9000f, 0f, 8000f)) for (y in listOf(-8000f, 0f, 8000f)) {
            val result = base.resize(side, 6, x, y, 1080, 980)
            assertTrue(result.height in .4f..1f && result.width in .4f..1f)
            for (width in listOf(240, 1080, 1600)) {
                val drawn = result.layoutWidth(width) * result.height
                assertEquals(width * result.width, drawn, .5f)
                val left = result.left(width, drawn, side)
                assertTrue(left >= 0 && left + drawn <= width + .5f)
            }
        }
    }
}
