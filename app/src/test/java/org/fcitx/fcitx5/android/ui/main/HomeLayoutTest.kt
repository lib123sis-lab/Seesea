// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import org.junit.Assert.*
import org.junit.Test

class HomeLayoutTest {
    @Test fun tabletCoverAndListKeepSeparateSpace() {
        assertFalse(HomeLayout.split(800, 1280))
        assertFalse(HomeLayout.split(720, 500))
        assertTrue(HomeLayout.split(1280, 800))
        for (width in 900..2100 step 50) {
            assertTrue(width - HomeLayout.panelWidth(width) >= 520)
            for (name in listOf("南看海", "Saturn", "Moon", "Everest", "Academy", "Custom")) {
                val figure = name in listOf("南看海", "Saturn", "Moon")
                val frame = HomeLayout.panelWidth(width)
                val pose = HomeLayout.artwork(name, frame, 640, 1024, 768, name == "南看海", figure)
                if (figure) {
                    assertTrue(pose.left >= 0 && pose.top >= 0)
                    assertTrue(pose.left + 1024 * pose.scale <= frame + .01f)
                    assertTrue(pose.top + 768 * pose.scale <= 640.01f)
                } else {
                    assertTrue(pose.left <= .01f && pose.top <= .01f)
                    assertTrue(pose.left + 1024 * pose.scale >= frame - .01f)
                    assertTrue(pose.top + 768 * pose.scale >= 639.99f)
                }
            }
        }
    }

    @Test fun panelsLeaveRoomForSettingsAndPreservePlanetBounds() {
        for (width in 900..2000 step 25) {
            for (name in listOf("Saturn", "Earth", "Moon", "Uranus", "Neptune", "Pluto", "Venus", "Mars",
                "Mercury", "Jupiter", "Sun", "AMOLEDBlack", "GroveDark", "AuroraLight", "Custom")) {
                val panel = HomeLayout.panelWidth(width, name)
                assertTrue(width - panel >= 520)
                val view = HomeLayout.artwork(name, panel, 435, 640, 325, false, true)
                assertTrue(view.left >= 0 && view.top >= 0)
                assertTrue(view.left + view.scale * 640 <= panel + .01f)
                assertTrue(view.top + view.scale * 325 <= 435.01f)
            }
        }
    }

    @Test fun onlyNearbyTransfersHasAHomeSummary() {
        assertTrue(HomeLayout.showSummary("home_nearby"))
        listOf("home_language", "home_theme", "home_translation", "about", "home_keyboard",
            "home_dictionary", "home_correction", "home_clipboard", "emoji", "backup_restore",
            "home_set_default_ime").forEach { assertFalse(HomeLayout.showSummary(it)) }
    }

    @Test fun boundedPhotoDecodeWithoutUpscalingSmallAssets() {
        assertEquals(1, HomeLayout.sample(720, 960, 1080))
        assertEquals(4, HomeLayout.sample(8192, 4096, 1280))
        assertEquals(4, HomeLayout.sample(4096, 8192, 1280))
    }

    @Test fun retainCentralFiguresAndUpperSummit() {
        assertTrue(HomeLayout.crop("Academy").y > .7f)
        assertTrue(HomeLayout.crop("Everest").y < .3f)
        assertEquals(HomeLayout.Crop(.5f, .5f), HomeLayout.crop("unknown"))
    }
}
