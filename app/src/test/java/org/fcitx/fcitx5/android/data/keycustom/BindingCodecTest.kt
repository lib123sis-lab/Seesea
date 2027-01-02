// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.backup.AndroidToolbarSettingsRestore
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.fcitx.fcitx5.android.data.backup.ToolbarSettingsRestore
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.junit.Assert.*
import org.junit.Test
import android.view.inputmethod.EditorInfo

class BindingCodecTest {
    private fun at(layout: String, id: String, gesture: KeyGesture = KeyGesture.TAP) =
        KeySlot(KeyRef(layout, id), gesture)

    @Test fun tapCountsKeepLegacyNamesAndRejectAmbiguousCounts() {
        val key = KeyRef("bar", "heightHandle")
        val actions = listOf(1, 2, 3, 5, 33, 100).associate {
            KeySlot(key, KeyGesture.taps(it)) to KeyBinding.Text("次数 $it")
        }
        val raw = BindingCodec.encode(actions)
        assertTrue(raw.contains("\"TAP\""))
        assertTrue(raw.contains("\"DOUBLE\""))
        assertEquals(actions, BindingCodec.decode(raw))
        assertTrue(AndroidToolbarSettingsRestore.customRules.getValue("entries").accepts(raw))
        for (invalid in listOf("TAPS_0", "TAPS_1", "TAPS_2", "TAPS_03", "TAPS_-3", "TAPS_999999999999", "TAPS_")) {
            assertFalse(BindingCodec.valid(raw.replace("\"TAPS_3\"", "\"$invalid\"")))
        }
    }

    @Test fun approvedCommandsSurviveBackupAndHaveLiveHandlers() {
        val ids = listOf("edit:paste", "edit:select-all", "edit:undo", "edit:clear",
            "edit:newline", "edit:send", "edit:search", "edit:done-next",
            "keyboard:script", "tool:settings") + org.fcitx.fcitx5.android.data.keyboard.KeyboardMode.compatible
            .map { "keyboard:mode:" + it.id }
        val rules = ids.mapIndexed { i, id ->
            at("pinyin_26", "a", KeyGesture.taps(i + 1)) to KeyBinding.Tool(id)
        }.toMap()
        val raw = BindingCodec.encode(rules)
        assertEquals(rules, BindingCodec.decode(raw))
        assertTrue(AndroidToolbarSettingsRestore.customRules.getValue("entries").accepts(raw))
        for (id in ids) {
            assertEquals(org.fcitx.fcitx5.android.input.keyboard.KeyAction.ToolAction(id),
                KeyBindings.action(KeyBinding.Tool(id)))
        }
        for (bad in listOf("keyboard:mode:", "keyboard:mode:bar", "keyboard:mode:picker",
            "keyboard:mode:numbers", "edit:copy", "edit:cut", "tool:manager", "tool:", "keyboard:next")) {
            assertFalse(BindingCodec.valid(raw.replace("edit:paste", bad)))
            assertEquals(null, KeyBindings.action(KeyBinding.Tool(bad)))
        }
    }

    @Test fun explicitEditingActionsKeepTheirMeaningAcrossFieldsAndGestures() {
        val fields = listOf(EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_NEXT,
            EditorInfo.IME_ACTION_SEND, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_DONE)
        for (field in fields) {
            val options = field or EditorInfo.IME_FLAG_NO_ENTER_ACTION
            assertNull(KeyCommands.editorAction(KeyCommands.NEWLINE, options))
            assertEquals(EditorInfo.IME_ACTION_SEND, KeyCommands.editorAction(KeyCommands.SEND, options))
            assertEquals(EditorInfo.IME_ACTION_SEARCH, KeyCommands.editorAction(KeyCommands.SEARCH, options))
            val expected = if (field == EditorInfo.IME_ACTION_NEXT) field else EditorInfo.IME_ACTION_DONE
            assertEquals(expected, KeyCommands.editorAction(KeyCommands.DONE_NEXT, options))
        }
        val rules = mapOf(
            at("english", "m", KeyGesture.UP) to KeyBinding.Tool(KeyCommands.SEARCH),
            at("bar", "liftL", KeyGesture.HOLD) to KeyBinding.Tool(KeyCommands.SEND),
            at("pinyin_9", "enter") to KeyBinding.Tool(KeyCommands.NEWLINE),
            at("pinyin_26", "space", KeyGesture.DOUBLE) to KeyBinding.Tool(KeyCommands.DONE_NEXT)
        )
        assertTrue(rules.values.all { KeyCommands.isEdit(it.id) })
        assertFalse(KeyCommands.isEdit("edit:unknown"))
        val raw = BindingCodec.encode(rules)
        assertEquals(rules, BindingCodec.decode(requireNotNull(BindingCodec.importEntries(raw))))
    }

    @Test fun fullTableKeepsIndependentTypedKeysAndSymbols() {
        val rules = mapOf(
            at("pinyin_26", "space", KeyGesture.UP) to KeyBinding.Tool("translation"),
            at("english", "space", KeyGesture.UP) to KeyBinding.Off,
            at("bar", "dots", KeyGesture.HOLD) to KeyBinding.Tool("clipboard"),
            at("bar", "t-more", KeyGesture.HOLD) to KeyBinding.Original(KeyGesture.TAP),
            at("bar", "t-night", KeyGesture.LEFT) to KeyBinding.Tool("system-settings"),
            at("bar", "t-compact-keyboard", KeyGesture.RIGHT) to KeyBinding.Tool("translation"),
            at("bar", "liftR") to KeyBinding.Tool("lift:compact-keyboard"),
            at("english", "k", KeyGesture.HOLD) to KeyBinding.Tool("compact-keyboard"),
            at("pinyin_26", "n", KeyGesture.taps(3)) to KeyBinding.Tool("night"),
            at("pinyin_26", "num1", KeyGesture.DOUBLE) to KeyBinding.Text("  ,\t启用\n "),
            at("numbers", "1", KeyGesture.TAP) to KeyBinding.Text("1"),
            at("pinyin_26", "m", KeyGesture.HOLD) to KeyBinding.Symbols(listOf("、", "，", ",", " ", "👨‍👩‍👧‍👦", "“”", "🇨🇳")),
            at("pinyin_9", "n1", KeyGesture.DOWN) to KeyBinding.Text("0"),
            at("handwriting", "center", KeyGesture.LEFT) to KeyBinding.Tool("lift:night")
        )
        val raw = BindingCodec.encode(rules)
        assertEquals(rules, BindingCodec.decode(raw))
        val sets = mapOf("个人方案" to rules, "原始" to emptyMap())
        val profiles = BindingCodec.encodeProfiles(sets)
        assertEquals(sets, BindingCodec.decodeProfiles(profiles))
        val backup = AndroidToolbarSettingsRestore.customRules
        assertTrue(backup.getValue("entries").accepts(raw))
        assertTrue(backup.getValue("profiles-v2").accepts(profiles))
        assertTrue(ToolbarSettingsRestore.liftRules.getValue("ink-center").accepts("voice"))
        for (id in listOf("night", "system-settings", "compact-keyboard")) {
            assertTrue(ToolbarSettingsRestore.liftRules.getValue("ink-center").accepts(id))
            val action = KeyBindings.action(KeyBinding.Tool(id))
            assertEquals(id, (action as org.fcitx.fcitx5.android.input.keyboard.KeyAction.ToolAction).id)
        }
        assertFalse(ToolbarSettingsRestore.liftRules.getValue("ink-center").accepts("unavailable-tool"))
    }

    @Test fun longTextSurvivesProfilesBackupRestoreAndLiveCommit() {
        val slot = at("pinyin_26", "a")
        val phrase = "  𠮷，👩🏽‍💻\t\"原样\"\n".repeat(500) + "末尾  "
        val rules = mapOf(slot to KeyBinding.Text(phrase))
        val profiles = mapOf("长文本" to rules)
        val store = "key_customizations"
        val values = mapOf(store to mapOf(
            KeyBindings.ENTRIES to BindingCodec.encode(rules),
            KeyBindings.PROFILES to BindingCodec.encodeProfiles(profiles)
        ))
        val bytes = BackupPreferenceValues.encode(values, values.mapValues { it.value.keys })
        val restored = AndroidToolbarSettingsRestore.plan(bytes, customOnly = true).values.getValue(store)
        val current = BindingCodec.decode(restored.getValue(KeyBindings.ENTRIES) as String)
        assertEquals(rules, current)
        assertEquals(profiles, BindingCodec.decodeProfiles(restored.getValue(KeyBindings.PROFILES) as String))
        assertEquals(KeyAction.CommitAction(phrase), KeyBindings.action(current.getValue(slot)))
    }

    @Test fun longLegacyTextMigratesWithoutRelaxingSymbolOrEmptyValueChecks() {
        val phrase = "汉字😀".repeat(100)
        val raw = "a\t\tt:$phrase\tPINYIN"
        val expected = mapOf(at("pinyin_26", "a", KeyGesture.DOUBLE) to KeyBinding.Text(phrase))
        assertEquals(expected, BindingCodec.decode(raw))
        assertEquals(expected, BindingCodec.decode(requireNotNull(BindingCodec.importEntries(raw))))
        assertFalse(BindingCodec.valid("v2\n" + """[["english","a","TAP","text",""]]"""))
        assertFalse(BindingCodec.valid("v2\n" + """[["english","a","TAP","symbols","$phrase"]]"""))
    }

    @Test fun migrationHandlesBothLegacyTablesWithoutChangingBarDefaults() {
        val legacy = KeyCustomSpecs.format(listOf(
            KeyCustomSpec("Q", listOf("汉"), doubleTapAction = "status"),
            KeyCustomSpec("q", listOf("E"), layout = KeyLayout.ENGLISH),
            KeyCustomSpec("01", doubleTapText = "零", layout = KeyLayout.NINE)
        ))
        val items = BindingCodec.decode(legacy)
        assertEquals(KeyBinding.Symbols(listOf("E")), items[at("english", "q", KeyGesture.HOLD)])
        assertEquals(KeyBinding.Symbols(listOf("汉")), items[at("pinyin_26", "q", KeyGesture.HOLD)])
        assertEquals(KeyBinding.Tool("more"), items[at("pinyin_26", "q", KeyGesture.DOUBLE)])
        assertEquals(KeyBinding.Text("零"), items[at("pinyin_9", "n1", KeyGesture.DOUBLE)])
        assertEquals(4, items.size)
        assertEquals(items, BindingCodec.decode(BindingCodec.encode(items)))
        assertTrue(BindingCodec.decode("").isEmpty())
    }

    @Test fun invalidPayloadNeverPartiallyReplacesBindings() {
        val row = """["bar","dots","TAP","tool","voice"]"""
        assertTrue(BindingCodec.valid("v2\n[$row]"))
        for (invalid in listOf(
            "v2\n[$row,$row]", "v2\n[", "v2\n[null]", "v2\n[$row,[]]",
            "v2\n[$row]".replace("voice", "lift:voice"),
            "v2\n[$row]".replace("voice", "settings"),
            "v2\n[$row]".replace("TAP", "UNKNOWN"),
            "v2\n[$row]".replace("bar", "unknown"),
            "v2\n[$row]".replace("voice", ""),
            "v2\n[$row]".replace("tool", "off")
        )) assertFalse(invalid, BindingCodec.valid(invalid))
        assertNull(KeyBindings.action(KeyBinding.Tool("pair")))
        assertNull(KeyBindings.action(KeyBinding.Tool("symbols")))
        assertNull(KeyBindings.action(KeyBinding.Off))
    }

    @Test fun moreThanLegacyLimitRoundTripsAndHugePayloadFailsInsteadOfTruncating() {
        val rules = (1..300).associate { at("symbols", it.toString()) to KeyBinding.Text("保持") }
        assertEquals(rules, BindingCodec.decode(BindingCodec.encode(rules)))
        val tooLarge = (1..900).associate { at("symbols", it.toString()) to KeyBinding.Text("字".repeat(60)) }
        assertTrue(runCatching { BindingCodec.encode(tooLarge) }.isFailure)
        assertTrue(runCatching { BindingCodec.encodeProfiles((1..13).associate { "方案$it" to emptyMap() }) }.isFailure)
    }
}
