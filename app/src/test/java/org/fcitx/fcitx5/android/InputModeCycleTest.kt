// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.modes.InputModeCycle
import org.fcitx.fcitx5.android.input.modes.InputModeCycle.Choice.*
import org.junit.Assert.*
import org.junit.Test

class InputModeCycleTest {
    @Test fun globeFollowsEveryEnabledKeyboardInOrder() {
        val modes = org.fcitx.fcitx5.android.data.keyboard.KeyboardMode.entries.map { it.id }
        assertEquals(14, modes.size)
        for (order in listOf(modes, modes.reversed(), listOf("pinyin_9", "pinyin_26"))) {
            order.forEachIndexed { i, id ->
                assertEquals(order[(i + 1) % order.size], InputModeCycle.shortNext(id, order))
            }
        }
        assertEquals("wubi", InputModeCycle.shortNext("english", listOf("wubi", "stroke")))
        assertEquals(null, InputModeCycle.shortNext("wubi", listOf("wubi")))
        assertEquals(null, InputModeCycle.shortNext("wubi", emptyList()))
    }

    @Test fun longPressCyclesBetweenChineseLayouts() {
        // 26 → 9 → handwriting → 26
        assertEquals(PINYIN_9, InputModeCycle.longNext(PINYIN_26, true))
        assertEquals(HANDWRITING, InputModeCycle.longNext(PINYIN_9, true))
        assertEquals(PINYIN_26, InputModeCycle.longNext(HANDWRITING, true))
        assertEquals(PINYIN_26, InputModeCycle.longNext(ENGLISH, true))
    }

    @Test fun disabledHandwritingAndPasswordDoNotEnterUnavailableModes() {
        assertEquals(PINYIN_26, InputModeCycle.longNext(PINYIN_9, false))
        for (current in InputModeCycle.Choice.entries) {
            assertEquals(ENGLISH, InputModeCycle.longNext(current, true, password = true))
        }
    }

    @Test fun choicesOrderAndLabels() {
        assertEquals(
            listOf(
                R.string.i18n_m2_mode_pinyin26,
                R.string.i18n_m2_mode_pinyin9,
                R.string.i18n_m2_mode_handwriting,
                R.string.i18n_m2_mode_english
            ),
            InputModeCycle.choices(true).map { it.labelRes }
        )
    }
}
