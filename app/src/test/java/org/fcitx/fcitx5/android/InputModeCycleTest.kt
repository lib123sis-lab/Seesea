// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.modes.InputModeCycle
import org.fcitx.fcitx5.android.input.modes.InputModeCycle.Choice.*
import org.junit.Assert.*
import org.junit.Test

class InputModeCycleTest {
    @Test fun shortPressStaysInTheCurrentChineseTriad() {
        // 26-key: 26 → handwriting → English → 26
        assertEquals(HANDWRITING, InputModeCycle.shortNext(PINYIN_26, PINYIN_26, true))
        assertEquals(ENGLISH, InputModeCycle.shortNext(HANDWRITING, PINYIN_26, true))
        assertEquals(PINYIN_26, InputModeCycle.shortNext(ENGLISH, PINYIN_26, true))
        // Nine-key: 9 → handwriting → English → 9 (same layout, not 26)
        assertEquals(HANDWRITING, InputModeCycle.shortNext(PINYIN_9, PINYIN_9, true))
        assertEquals(ENGLISH, InputModeCycle.shortNext(HANDWRITING, PINYIN_9, true))
        assertEquals(PINYIN_9, InputModeCycle.shortNext(ENGLISH, PINYIN_9, true))
    }

    @Test fun longPressCyclesBetweenChineseLayouts() {
        // 26 → 9 → handwriting → 26
        assertEquals(PINYIN_9, InputModeCycle.longNext(PINYIN_26, true))
        assertEquals(HANDWRITING, InputModeCycle.longNext(PINYIN_9, true))
        assertEquals(PINYIN_26, InputModeCycle.longNext(HANDWRITING, true))
        assertEquals(PINYIN_26, InputModeCycle.longNext(ENGLISH, true))
    }

    @Test fun disabledHandwritingAndPasswordDoNotEnterUnavailableModes() {
        assertEquals(ENGLISH, InputModeCycle.shortNext(PINYIN_26, PINYIN_26, false))
        assertEquals(PINYIN_26, InputModeCycle.shortNext(ENGLISH, PINYIN_26, false))
        assertEquals(PINYIN_26, InputModeCycle.longNext(PINYIN_9, false))
        for (current in InputModeCycle.Choice.entries) {
            assertEquals(ENGLISH, InputModeCycle.shortNext(current, current, true, password = true))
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
