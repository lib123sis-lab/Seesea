// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardSizeRowsTest {
    @Test fun onlyTheSelectedFloatingSizeShowsFloatingOptions() {
        val sizes = listOf(Mode.FULL, Mode.FLOATING, Mode.ONE_HAND, Mode.FLOATING, Mode.HANDED)
        assertEquals(listOf(false, true, false, true, false),
            sizes.map { LanguageRow.KeyboardSize(it).showFloatingOptions })
    }
}
