// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import org.junit.Assert.*
import org.junit.Test

class HomeLayoutTest {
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
