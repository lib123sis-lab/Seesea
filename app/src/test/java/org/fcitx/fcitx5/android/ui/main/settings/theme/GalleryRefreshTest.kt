// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryRefreshTest {
    @Test fun clippedCardsScheduleNoCallbacksUntilVisible() {
        assertNull(GalleryRefresh.delay(false, true))
        assertNull(GalleryRefresh.delay(false, false))
        assertEquals(100L, GalleryRefresh.delay(true, true))
        assertEquals(1500L, GalleryRefresh.delay(true, false))
    }
}
