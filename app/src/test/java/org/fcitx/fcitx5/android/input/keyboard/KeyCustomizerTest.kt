/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpec
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyCustomizerTest {
    @Test fun everyChinesePairWorksBothWaysAndRejectsInvalidBindings() {
        val bindings = org.fcitx.fcitx5.android.data.keycustom.BarBindings
        assertEquals("handwriting", bindings.default("more"))
        assertEquals("pair", bindings.default("layout"))
        assertEquals(listOf("pinyin_26", "pinyin_9"), bindings.pair(null))
        assertEquals(9, bindings.chinese.distinct().size)
        var cases = 0
        for (a in bindings.chinese) for (b in bindings.chinese) {
            if (a == b) continue
            val pair = bindings.pair("$a,$b")
            assertTrue(bindings.validPair(listOf(a, b)))
            assertEquals(listOf(a, b), pair)
            assertEquals(b, bindings.next(pair, a))
            assertEquals(a, bindings.next(pair, b))
            assertEquals(a, bindings.next(pair, "english"))
            cases++
        }
        assertEquals(72, cases)
        assertEquals("ink-keys", bindings.surface("pinyin_26", true))
        assertEquals("handwriting", bindings.surface("handwriting", true))
        assertEquals("wubi", bindings.surface("wubi", true))
        assertEquals("pinyin_9", bindings.surface("pinyin_9", false))
        assertEquals(listOf("ink-keys", "handwriting"), bindings.pair("ink-keys,handwriting"))
        for (value in listOf("stroke,stroke","english,handwriting","english,wubi","wubi,stroke,sp_ms")) {
            assertTrue(!bindings.validPair(value.split(',')))
            assertEquals(bindings.chinese.take(2), bindings.pair(value))
        }
        val actions = mapOf("more" to "handwriting", "layout" to "pair")
        for (button in bindings.buttons) {
            assertEquals(actions[button] ?: "none", bindings.default(button))
        }
    }

    @Test fun everyActionHasADispatchAndEveryTypingModeHasItsOwnScope() {
        for ((id, _) in KeyCustomSpecs.ACTIONS) assertTrue(id, KeyCustomizer.actionFor(id) != null)
        val modes = org.fcitx.fcitx5.android.data.keyboard.KeyboardMode.entries.filterNot { it.id == "handwriting" }
        assertEquals(modes.size, modes.mapNotNull { KeyLayout.forMode(it.id) }.distinct().size)
        val rules = modes.map { KeyCustomSpec("a", listOf("汉"), layout = requireNotNull(KeyLayout.forMode(it.id))) }
        assertEquals(rules, KeyCustomSpecs.parseTable(KeyCustomSpecs.format(rules)))
        assertEquals(null, KeyLayout.forMode("handwriting"))
        assertEquals(listOf(KeyLayout.WUBI, KeyLayout.NINE), KeyLayout.enabled(listOf("wubi","handwriting","pinyin_9")))
        assertEquals(listOf(KeyLayout.ENGLISH), KeyLayout.enabled(listOf("english")))
        assertEquals(listOf(KeyLayout.ENGLISH, KeyLayout.PINYIN), KeyLayout.enabled(listOf("english","pinyin_26")))
    }


    @Test fun oldRulesSplitOnlyOnceAndEachSideCanBeDeletedIndependently() {
        val old = KeyCustomSpec("a", listOf("甲"), doubleTapAction = "clipboard")
        val english = old.copy(layout = KeyLayout.ENGLISH, popup = listOf("A"))
        val split = KeyCustomSpecs.splitLegacy(listOf(old, english))
        assertEquals(listOf(english, old.copy(layout = KeyLayout.PINYIN)), split)
        val remaining = KeyCustomSpecs.parseTable(KeyCustomSpecs.format(split.drop(1)))
        assertEquals(listOf(old.copy(layout = KeyLayout.PINYIN)), KeyCustomSpecs.splitLegacy(remaining))
        val full = KeyCustomSpecs.splitLegacy(List(96) { old.copy(key = it.toString()) })
        assertEquals(192, full.size)
        assertEquals(full, KeyCustomSpecs.parseTable(KeyCustomSpecs.format(full)))
    }

    @Test fun scopedRulesRoundTripAndOverrideLegacyKeys() {
        val rules = listOf(KeyCustomSpec("q", listOf("汉"), layout = KeyLayout.PINYIN),
            KeyCustomSpec("q", listOf("E"), layout = KeyLayout.ENGLISH),
            KeyCustomSpec("2", listOf("二"), layout = KeyLayout.NINE),
            KeyCustomSpec("q", listOf("旧")))
        assertEquals(rules, KeyCustomSpecs.parseTable(KeyCustomSpecs.format(rules)))
        assertEquals("汉", KeyCustomizer.apply(layout(), rules).first().first().popupKeys()?.first())
        assertEquals("E", KeyCustomizer.apply(layout(), rules, KeyLayout.ENGLISH).first().first().popupKeys()?.first())
        val nine = KeyCustomizer.apply(NineKeySentenceKeyboard.Layout, rules, KeyLayout.NINE)
        assertEquals("二", nine.first()[1].popupKeys()?.first())
    }

    private fun layout() = listOf(
        listOf(SymbolKey("q"), SymbolKey("w")),
        listOf(SymbolKey("a"))
    )

    private fun KeyDef.text(): String = (appearance as KeyDef.Appearance.Text).displayText

    private fun KeyDef.popupKeys(): Array<String>? =
        (popup?.firstOrNull() as? KeyDef.Popup.Keyboard)?.keys

    private fun KeyDef.doubleTap(): KeyDef.Behavior.DoubleTap? =
        behaviors.filterIsInstance<KeyDef.Behavior.DoubleTap>().firstOrNull()

    @Test
    fun `no spec leaves the layout untouched`() {
        val layout = layout()
        val out = KeyCustomizer.apply(layout, emptyList())
        assertTrue(layout === out)
    }

    @Test
    fun `popup replaces the key long press panel`() {
        val out = KeyCustomizer.apply(layout(), listOf(KeyCustomSpec("q", popup = listOf("★", "☆", "~"))))
        val keys = out[0][0]
        assertEquals("q", keys.text())
        assertEquals(listOf("★", "☆", "~"), keys.popupKeys()?.toList())
        // 第二个键不该受影响
        assertEquals(null, out[0][1].popupKeys())
    }

    @Test
    fun `default popup chars come from the real layout`() {
        assertEquals(listOf("A"), KeyCustomizer.defaultPopupChars("a"))
        assertTrue(KeyCustomizer.defaultPopupChars("not-a-key").isEmpty())
        // 字母键的默认长按面板只有一个字符面板，取回来就是它自己
        assertEquals(listOf("Q"), KeyCustomizer.defaultPopupChars("q"))
    }

    @Test
    fun `customizes the real qwerty layout including alt text keys`() {
        val out = KeyCustomizer.apply(TextKeyboard.Layout, listOf(KeyCustomSpec("a", popup = listOf("★", "☆"))))
        val row = out.first { row -> row.any { (it.appearance as? KeyDef.Appearance.Text)?.displayText == "A" } }
        val key = row.first { (it.appearance as? KeyDef.Appearance.Text)?.displayText == "A" }
        assertEquals(listOf("★", "☆"), key.popupKeys()?.toList())
        val untouched = out.first().first { (it.appearance as? KeyDef.Appearance.Text)?.displayText == "Q" }
        assertEquals(null, untouched.popupKeys()?.takeIf { it.size == 2 })
    }

    @Test
    fun `double tap text waits for the second tap`() {
        val out = KeyCustomizer.apply(layout(), listOf(KeyCustomSpec("q", doubleTapText = "hello@example.com")))
        val dt = out[0][0].doubleTap()
        assertEquals(true, dt?.deferSingleClick)
        assertEquals(KeyAction.CommitAction("hello@example.com"), dt?.action)
    }

    @Test
    fun `double tap action maps to the built in action`() {
        val out = KeyCustomizer.apply(layout(), listOf(KeyCustomSpec("a", doubleTapAction = "calculator")))
        val dt = out[1][0].doubleTap()
        assertEquals(true, dt?.deferSingleClick)
        assertEquals(KeyAction.CalculatorAction, dt?.action)
    }


    @Test
    fun `matching ignores letter case`() {        val out = KeyCustomizer.apply(layout(), listOf(KeyCustomSpec("Q", popup = listOf("★"))))
        assertEquals(listOf("★"), out[0][0].popupKeys()?.toList())
    }
}
