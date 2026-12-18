// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusedOptionsTest {
    private val pool = listOf("可不可以", "苦不堪言", "可", "苦", "不", "可不", "可怕")
    @Test fun firstUsesSingleNativeIds() {
        assertEquals(listOf(2, 3), FocusedOptions.select(pool, listOf("可", "苦")) { false })
    }
    @Test fun middlePreservesTheSelectedPrefix() {
        assertEquals(listOf(5), FocusedOptions.select(pool, listOf("可不", "苦不")) { false })
        assertEquals(listOf(0), FocusedOptions.select(pool, listOf("可不可", "苦不堪")) { false })
        assertEquals(emptyList<Int>(), FocusedOptions.select(pool, listOf("可不可")) { it == "可不可以" })
    }
}
