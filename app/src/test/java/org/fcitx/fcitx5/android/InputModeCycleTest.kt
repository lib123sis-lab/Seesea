// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.modes.EditorStateContract
import org.fcitx.fcitx5.android.input.modes.EditorSurface
import org.fcitx.fcitx5.android.input.modes.InputModeCycle
import org.fcitx.fcitx5.android.input.modes.InputModeCycle.Choice.*
import org.junit.Assert.*
import org.junit.Test

class InputModeCycleTest {
    @Test fun draftRestorationExpiresAcrossGlobePairAndEditorSwitches() {
        var session = 1L
        var revision = 0L
        var layout = "pinyin_26"
        val editor = EditorStateContract({ session }, { revision }, { layout })
        val first = editor.begin(EditorSurface.KEYBOARD)
        val second = editor.begin(EditorSurface.KEYBOARD)
        val picker = editor.begin(EditorSurface.PICKER)
        assertFalse(editor.isCurrent(first))
        assertTrue(editor.isCurrent(second))
        assertTrue(editor.isCurrent(picker))
        layout = "pinyin_9"
        assertFalse(editor.isCurrent(second))
        assertFalse(editor.isCurrent(picker))
        layout = "pinyin_26"
        revision++
        assertFalse(editor.isCurrent(second))
        assertFalse(editor.isCurrent(picker))
        val third = editor.begin(EditorSurface.KEYBOARD)
        assertTrue(editor.isCurrent(third))
        session++
        assertFalse(editor.isCurrent(third))
    }

    @Test fun legacyNavigationUsesVisibleBarsOnly() {
        val nav = org.fcitx.fcitx5.android.input.LegacyNavigation
        assertEquals(42, nav.bottom(42, 90, 126))
        assertEquals(0, nav.bottom(0, 90, 126))
        assertEquals(0, nav.bottom(980, 90, 126))
        assertEquals(0, nav.bottom(1000, 1000, 0))
    }

    @Test fun savingAnyChinesePairKeepsTheLiveKeyboardAndGlobe() {
        val bindings = org.fcitx.fcitx5.android.data.keycustom.BarBindings
        val store = org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
        assertFalse(store.requiresNewKeys(bindings.PAIR))
        assertTrue(store.requiresNewKeys("entries"))
        assertTrue(store.requiresNewKeys(null))
        val layouts = bindings.chinese
        assertEquals(9, layouts.distinct().size)
        val globe = listOf("pinyin_26", "english")
        assertFalse("ink-keys" in org.fcitx.fcitx5.android.data.keyboard.KeyboardMode.entries.map { it.id })
        for (first in layouts) for (second in layouts - first) {
            val pair = bindings.pair("$first,$second")
            assertEquals(first, bindings.next(pair, second))
            assertEquals(second, bindings.next(pair, first))
            assertEquals(first, bindings.next(pair, "english"))
            assertEquals(if (first == "pinyin_26") "english" else "pinyin_26",
                InputModeCycle.shortNext(first, globe))
        }
    }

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
