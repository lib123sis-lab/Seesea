// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import org.junit.Assert.assertEquals
import org.junit.Test

class BarToolsTest {
    @Test fun skinCannotPromoteHiddenOrGridToolsOrDisplaceMore() {
        val visible = listOf("clipboard", "translation", "layout", "more")
        val preferred = listOf("unknown", "more", "layout", "manager", "voice", "layout", "penguin")
        assertEquals(listOf("layout", "clipboard", "translation", "more"), orderBarTools(visible, preferred))
        assertEquals(listOf("clipboard", "translation", "layout", "more"), orderBarTools(visible, emptyList()))
        assertEquals(listOf("more"), orderBarTools(listOf("more"), preferred))
    }
}
