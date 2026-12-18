/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard.dsl

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the data-driven layout contracts: the JSON in `tools/contracts/layouts/` must describe the
 * layout that ships in [TextKeyboard] exactly. Refactoring a layout
 * into data therefore cannot silently change key order, labels, widths, actions or popups.
 *
 * No Robolectric is needed: this only reads the companion `Layout` lists, which are plain Kotlin
 * values, and `R.id.*` constants are compile-time ints.
 */
class LayoutSpecConsistencyTest {

    @Test
    fun textContractMatchesShippedLayout() {
        assertLayoutMatches(loadSpec("text.json"), TextKeyboard.Layout)
    }

    @Test
    fun contractRowsStayWithinTheWidthBudget() {
        for (file in listOf("text.json")) {
            val spec = loadSpec(file)
            spec.rows.forEachIndexed { rowIndex, row ->
                assertTrue("$file row $rowIndex is empty", row.keys.isNotEmpty())
                val sum = row.keys.sumOf { it.width.toDouble() }
                assertTrue("$file row $rowIndex width sum $sum > 1", sum <= 1.0001)
                assertTrue(
                    "$file row $rowIndex has multiple zero-width keys",
                    row.keys.count { it.width == 0f } <= 1
                )
            }
        }
    }

    private fun assertLayoutMatches(spec: KeyboardLayoutSpec, actual: List<List<KeyDef>>) {
        assertEquals("${spec.name} row count", spec.rows.size, actual.size)
        spec.rows.forEachIndexed { rowIndex, row ->
            assertEquals("${spec.name} row $rowIndex key count", row.keys.size, actual[rowIndex].size)
            row.keys.forEachIndexed { keyIndex, expected ->
                assertKeyMatches(
                    "${spec.name} row $rowIndex key $keyIndex",
                    expected,
                    actual[rowIndex][keyIndex]
                )
            }
        }
    }

    private fun assertKeyMatches(where: String, spec: KeySpec, actual: KeyDef) {
        assertEquals("$where width", spec.width, actual.appearance.percentWidth, 1e-6f)
        assertEquals("$where variant", spec.variant, actual.appearance.variant.name)

        if (spec.label != null) {
            assertTrue("$where should be a text key", actual.appearance is KeyDef.Appearance.Text)
            val appearance = actual.appearance as KeyDef.Appearance.Text
            assertEquals("$where label", spec.label, appearance.displayText)
            if (spec.alt != null) {
                assertTrue(
                    "$where should be an alt-text key",
                    appearance is KeyDef.Appearance.AltText
                )
                assertEquals(
                    "$where alt",
                    spec.alt,
                    (appearance as KeyDef.Appearance.AltText).altText
                )
            }
        } else {
            assertTrue(
                "$where should be an image key",
                actual.appearance is KeyDef.Appearance.Image ||
                    actual.appearance is KeyDef.Appearance.ImageText
            )
        }
        if (spec.imageViewId != null) {
            assertEquals("$where view id", spec.imageViewId, viewIdName(actual.appearance.viewId))
        }

        val press = actual.behaviors.filterIsInstance<KeyDef.Behavior.Press>().singleOrNull()
        assertNotNull("$where missing Press behavior", press)
        assertEquals("$where press", spec.press, encodeAction(press!!.action))
        assertOptionalAction(
            where, "longPress", spec.longPress,
            actual.behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().singleOrNull()?.action
        )
        assertOptionalAction(
            where, "repeat", spec.repeat,
            actual.behaviors.filterIsInstance<KeyDef.Behavior.Repeat>().singleOrNull()?.action
        )
        assertOptionalAction(
            where, "swipe", spec.swipe,
            actual.behaviors.filterIsInstance<KeyDef.Behavior.Swipe>().singleOrNull()?.action
        )
        assertOptionalAction(
            where, "doubleTap", spec.doubleTap,
            actual.behaviors.filterIsInstance<KeyDef.Behavior.DoubleTap>().singleOrNull()?.action
        )

        val popups = actual.popup.orEmpty()
        if (spec.popupKeyboard != null) {
            val keyboard = popups.filterIsInstance<KeyDef.Popup.Keyboard>().singleOrNull()
            assertNotNull("$where missing keyboard popup", keyboard)
            assertEquals("$where popup keyboard", spec.popupKeyboard, keyboard!!.label)
        }
        if (spec.popupPreview != null) {
            val preview = popups.filterIsInstance<KeyDef.Popup.Preview>()
                .firstOrNull { it !is KeyDef.Popup.AltPreview }
            assertEquals("$where popup preview", spec.popupPreview, preview?.content)
        }
        if (spec.popupAltPreview != null) {
            val preview = popups.filterIsInstance<KeyDef.Popup.AltPreview>().firstOrNull()
            assertEquals("$where popup alt preview", spec.popupAltPreview, preview?.alternative)
        }
        if (spec.popupMenu != null) {
            val menu = popups.filterIsInstance<KeyDef.Popup.Menu>().singleOrNull()
            assertNotNull("$where missing menu popup", menu)
            if (menu!!.itemsProvider != null) {
                // Dynamic menus (e.g. the comma key) resolve their entries at long-press time.
                assertTrue("$where popup menu is dynamic but has no static fallback", menu.items.isEmpty())
            } else {
                assertEquals("$where popup menu", spec.popupMenu, menu.items.map { it.label })
            }
        }
    }

    private fun assertOptionalAction(
        where: String,
        name: String,
        expected: String?,
        actual: KeyAction?
    ) {
        if (expected == null) return
        assertNotNull("$where missing $name behavior", actual)
        assertEquals("$where $name", expected, encodeAction(actual!!))
    }

    private fun assertKeySpecEquals(where: String, expected: KeySpec, actual: KeySpec) {
        assertEquals(where, expected.copy(width = 0f), actual.copy(width = 0f))
        assertEquals("$where width", expected.width, actual.width, 1e-6f)
    }

    private fun encodeAction(action: KeyAction): String = when (action) {
        is KeyAction.FcitxKeyAction -> "FcitxKeyAction:${action.act}"
        is KeyAction.SymAction -> "SymAction:${symName(action.sym.sym)}"
        is KeyAction.CapsAction -> "CapsAction:${action.lock}"
        is KeyAction.LayoutSwitchAction -> "LayoutSwitchAction:${action.act}"
        KeyAction.LangSwitchAction -> "LangSwitchAction"
        KeyAction.LangSwitchShortAction -> "LangSwitchAction"
        KeyAction.LangSwitchLongAction -> "LangSwitchLongAction"
        KeyAction.ShowInputMethodPickerAction -> "ShowInputMethodPickerAction"
        KeyAction.ClearAllTextAction -> "ClearAllTextAction"
        KeyAction.SpaceLongPressAction -> "SpaceLongPressAction"
        KeyAction.SendAction -> "SendAction"
        is KeyAction.PickerSwitchAction -> "PickerSwitchAction:${action.key}"
        else -> "UnsupportedAction"
    }

    private fun symName(sym: Int): String = when (sym) {
        FcitxKeyMapping.FcitxKey_BackSpace -> "BackSpace"
        FcitxKeyMapping.FcitxKey_space -> "space"
        FcitxKeyMapping.FcitxKey_Return -> "Return"
        else -> "0x" + sym.toString(16)
    }

    private fun viewIdName(id: Int): String = when (id) {
        R.id.button_backspace -> "button_backspace"
        R.id.button_caps -> "button_caps"
        R.id.button_lang -> "button_lang"
        R.id.button_space -> "button_space"
        R.id.button_return -> "button_return"
        else -> "viewId:$id"
    }

    private fun loadSpec(name: String): KeyboardLayoutSpec {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "tools/contracts/layouts/$name")
            if (candidate.isFile) return KeyboardLayoutSpec.decodeFile(candidate)
            dir = dir.parentFile
        }
        throw AssertionError(
            "cannot find tools/contracts/layouts/$name from ${System.getProperty("user.dir")}"
        )
    }

    private companion object {
        const val ONE_THIRD_WIDTH = 0.33333334f
    }
}
