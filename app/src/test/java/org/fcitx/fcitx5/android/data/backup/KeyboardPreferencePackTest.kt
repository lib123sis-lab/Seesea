// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.MemoryPreferences
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore as Modes
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard as Compact
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles as Profiles
import org.fcitx.fcitx5.android.input.keyboard.NineKeySideColumn as Column
import org.fcitx.fcitx5.android.input.picker.PickerData
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class KeyboardPreferencePackTest {
    @Test fun legacyProjectionIsStableBeforeAndAfterFirstSelectionOrRestore() {
        for (mode in KeyboardMode.compatible) {
            val prefs = mapOf(Modes.PREFS to mapOf(Modes.KEY_CURRENT to mode.id))
            val encoded = AndroidBackupPreferences.capture(emptyList(), portable = prefs) { name ->
                if (name == Modes.IME_PREFS) MemoryPreferences(Modes.IME_MODE to "STALE",
                    Modes.IME_NINE_KEY to (mode != KeyboardMode.Pinyin9)).shared else MemoryPreferences().shared
            }
            val decoded = BackupPreferenceRules.decode(encoded, AndroidBackupRestoreRules.extras)
            assertEquals(KeyboardPreferencePack.updates(prefs, emptyMap<String, Any>())[Modes.IME_PREFS],
                decoded[Modes.IME_PREFS])
            assertEquals(mode.imeModeName, decoded.getValue(Modes.IME_PREFS)[Modes.IME_MODE])
            assertEquals(mode == KeyboardMode.Pinyin9, decoded.getValue(Modes.IME_PREFS)[Modes.IME_NINE_KEY])
        }
    }

    private val pack = KeyboardPreferencePack
    private val allowed = pack.rules.mapValues { it.value.keys }

    private fun admitted(values: Map<String, Map<String, Any>>): Map<String, Map<String, Any>> {
        val payload = BackupPreferenceValues.encode(values, allowed)
        return pack.normalize(BackupPreferenceRules.decode(payload, pack.rules, skipUnknown = true))
    }

    @Test fun everyModeRestoresItsOwnIdAndOrderWithoutBeingFlattenedToEnglishOrPinyin() {
        val order = KeyboardMode.compatible.reversed().map { it.id }.joinToString(",")
        for (mode in KeyboardMode.compatible) {
            val source = mapOf(Modes.PREFS to mapOf("enabled" to order, "order" to order, "current" to mode.id))
            val saved = admitted(pack.capture(source, tablet = false))
            val old = mapOf(Modes.IME_PREFS to mapOf("mode" to "ENGLISH", "nine-key" to false))
            val plan = KeyboardSettingsRestore.plan(old, emptySet(), saved)
            assertNull(plan.legacyMode)
            val writes = pack.updates(plan.portable, emptyMap<String, Any>())
            val actual = writes.getValue(Modes.PREFS)
            assertEquals(mode.id, actual["current"])
            assertEquals(order, actual["order"])
            assertEquals(order, actual["enabled"])
            assertEquals(true, actual["legacy_mapped"])
            val projection = writes.getValue(Modes.IME_PREFS)
            assertEquals(mode.imeModeName, projection["mode"])
            assertEquals(mode == KeyboardMode.Pinyin9, projection["nine-key"])
        }
    }

    @Test fun retiredOrMissingModesNeverEraseTheValidSelectionOrDisableEveryKeyboard() {
        val current = admitted(mapOf(Modes.PREFS to mapOf(
            "order" to "retired,fr,ko,ko,ja", "enabled" to "ko,fr,retired,fr", "current" to "ja"
        ))).getValue(Modes.PREFS)
        assertEquals("fr,ko", current["enabled"])
        assertEquals("fr", current["current"])
        assertEquals(KeyboardMode.compatible.size, (current["order"] as String).split(',').size)
        val absent = admitted(mapOf(Modes.PREFS to mapOf("enabled" to "retired", "current" to "retired")))
        assertFalse(Modes.PREFS in absent)
        val old = mapOf(Modes.IME_PREFS to mapOf("mode" to "PINYIN", "nine-key" to true))
        assertEquals("pinyin_9", KeyboardSettingsRestore.plan(old, emptySet(), absent).legacyMode?.modeId)
        assertEquals("pinyin_9", pack.capture(old, false).getValue(Modes.PREFS)["current"])
    }

    @Test fun activeLayoutSideAndWindowPoliciesRoundTripWithoutCarryingUnknownKeys() {
        for (mode in Compact.Mode.entries) for (side in Compact.Side.entries) {
            val fields = mapOf(
                "mode" to mode.name, "side" to side.name, "auto-window" to true, "lock-size" to true,
                "apps" to setOf("org.game", "net.editor", "com.school"),
                "app:org.game" to "ALWAYS", "app:net.editor" to "WINDOW_ONLY", "app:com.school" to "NEVER"
            )
            val saved = admitted(pack.capture(mapOf(Compact.PREFS to (fields + ("obsolete" to 7))), false))
            val old = mapOf("app:org.removed" to "NEVER", "unrelated" to true)
            val writes = pack.updates(saved, old).getValue(Compact.PREFS)
            assertEquals(fields + ("app:org.removed" to null), writes)
        }
    }

    @Test fun unsupportedPackageRulesAreSkippedWithoutClearingLocalChoices() {
        val invalid = setOf("bad/path=ALWAYS", "bad=name=NEVER", "example.app=UNKNOWN",
            "ambiguous.app=ALWAYS", "ambiguous.app=NEVER", "org." + "a".repeat(252) + "=NEVER")
        val saved = admitted(mapOf(Compact.PREFS to mapOf(
            "app-rules" to invalid, "mode" to "DELETED", "side" to "RIGHT")))
        assertEquals(mapOf("side" to "RIGHT"), saved.getValue(Compact.PREFS))
        val mixed = admitted(mapOf(Compact.PREFS to mapOf("app-rules" to (invalid + "org.ok=NEVER"))))
        assertEquals(setOf("org.ok=NEVER"), mixed.getValue(Compact.PREFS)["app-rules"])
    }

    @Test fun orientationProfilesUseDpAndFractionsAndKeepIndependentHandSizes() {
        val profiles = buildMap<String, Any> {
            for (o in Profiles.Orientation.entries) {
                put(Profiles.handPrefix(o) + "width", .4f + .1f * o.ordinal)
                put(Profiles.handPrefix(o) + "height", 1f)
                for (m in Profiles.Mode.entries) putAll(Profiles.updates(Profiles.Scope(m, o),
                    Profiles.Snapshot(.2f * o.ordinal, 1f, 300 + o.ordinal, 180 + m.ordinal)))
            }
        }
        val saved = admitted(pack.capture(mapOf(Profiles.PREFS to profiles), true))
        assertEquals(profiles, saved[Profiles.PREFS])
        val scope = Profiles.Scope(Profiles.Mode.FLOATING, Profiles.Orientation.PORTRAIT)
        val bad = profiles + mapOf(Profiles.prefix(scope) + "width-dp" to Int.MAX_VALUE,
            Profiles.handPrefix(scope.orientation) + "height" to .2f)
        val clean = admitted(mapOf(Profiles.PREFS to bad)).getValue(Profiles.PREFS)
        assertTrue(clean.keys.none { it.startsWith(Profiles.prefix(scope)) || it.startsWith(Profiles.handPrefix(scope.orientation)) })
        assertTrue(clean.keys.any { it.contains("landscape") })
    }

    @Test fun newArchivesIncludeDefaultsAndResolveLegacyUnscopedGeometryWithoutExportingIt() {
        val phone = admitted(pack.capture(emptyMap(), false))
        val tablet = admitted(pack.capture(mapOf(Profiles.PREFS to mapOf("position-x" to .75f)), true))
        assertEquals(false, phone.getValue(Compact.PREFS)["auto-window"])
        assertEquals(true, tablet.getValue(Compact.PREFS)["auto-window"])
        assertEquals(0, phone.getValue(Column.PREFS)[Column.KEY_WIDTH_DP])
        assertEquals("pinyin_26,pinyin_9,handwriting,english", phone.getValue(Modes.PREFS)["enabled"])
        val layout = tablet.getValue(Profiles.PREFS)
        assertFalse("position-x" in layout)
        assertEquals(.75f, layout["profile-v1/floating/portrait/position-x"])
        assertEquals(.75f, layout["one-hand-v1/LANDSCAPE/height"])
        val defaults = pack.updates(phone, mapOf("app:old.game" to "ALWAYS"))
        assertEquals(emptySet<String>(), defaults.getValue(Compact.PREFS)["apps"])
        assertEquals(true, defaults.getValue(Compact.PREFS).containsKey("app:old.game"))
        assertNull(defaults.getValue(Compact.PREFS)["app:old.game"])
    }

    @Test fun activeToolChoicesTravelSeparatelyFromRevisionsAndModelTuning() {
        val active = mapOf(
            "voice-cn-enabled" to false, "handwriting-enabled" to true, "handwriting-on-keyboard" to true,
            "keyboardHeightDragRatio" to 1.3f, "keyboardHeightScale" to .9f,
            "nine_key_side_column_mode" to "symbols", "spell_suggest_enabled" to false, "spell_autocorrect" to true,
            "english_sentence_habits" to false
        )
        val local = mapOf("handwriting-fusion-track-weight" to .5f, "voice-cn-enabled-revision" to 77L,
            "voice-default-disabled" to true, "handwriting-pause-ms" to 700L, "nine_key_expanded_density" to "comfortable")
        val old = mapOf(Modes.IME_PREFS to (active + local))
        val bytes = BackupPreferenceValues.encode(old, old.mapValues { it.value.keys })
        val imported = BackupPreferenceRules.decode(bytes, pack.rules, skipUnknown = true)
        assertEquals(active, imported.getValue(Modes.IME_PREFS))
        val saved = admitted(pack.capture(mapOf(Modes.IME_PREFS to (active + local),
            Column.PREFS to mapOf(Column.KEY_WIDTH_DP to 56)), false))
        val tools = saved.getValue(Modes.IME_PREFS)
        assertEquals(active, tools.filterKeys { it in active })
        assertTrue(tools.keys.intersect(local.keys).isEmpty())
        assertEquals(56, saved.getValue(Column.PREFS)[Column.KEY_WIDTH_DP])
        assertTrue(admitted(mapOf(Modes.IME_PREFS to mapOf(
            "keyboardHeightDragRatio" to 0f, "keyboardHeightScale" to 10f, "handwriting-enabled" to "true",
            "nine_key_side_column_mode" to "retired"), Column.PREFS to mapOf(Column.KEY_WIDTH_DP to 999))).isEmpty())
    }

    @Test fun pickerPinsRoundTripInOrderAndLeaveBothLocalHistoriesAlone() {
        val name = "picker_recently_used"
        val emoji = listOf("@img:coolapk/120.png", "😀") + PickerData.PinnedRecentEmoji
        val expected = mapOf(
            "Emoji.pinned" to Json.encodeToString<List<String>>(emoji), "Emoji.seeded" to true,
            "Emoticon.pinned" to """[":D","(^_^)"]"""
        )
        val localHistory = mapOf("Emoji" to """["😎"]""", "Emoticon" to """[":)"]""")
        val fields = expected + mapOf("Emoji" to """["😂"]""", "Emoticon" to """[";)"]""",
            "Emoticon.seeded" to true, "Symbol.pinned" to """["?"]""")
        val saved = pack.capture(mapOf(name to fields), tablet = false)
        assertEquals(expected, saved[name])
        val writes = pack.updates(admitted(saved), emptyMap<String, Any>()).getValue(name)
        assertEquals(expected + localHistory, localHistory + writes)
    }

    @Test fun explicitEmptyPinsStayEmptyButCorruptOrUnseededListsDoNotClearLocalPins() {
        val name = "picker_recently_used"
        val cleared = mapOf("Emoji.pinned" to "[]", "Emoji.seeded" to true, "Emoticon.pinned" to "[]")
        assertEquals(cleared, admitted(pack.capture(mapOf(name to cleared), true))[name])
        assertFalse(name in pack.capture(emptyMap(), false))
        for (invalid in listOf(
            mapOf("Emoji.seeded" to true), mapOf("Emoji.pinned" to "[]", "Emoji.seeded" to false),
            mapOf("Emoji.pinned" to """["@img:tieba/64.png"]""", "Emoji.seeded" to true),
            mapOf("Emoji.pinned" to "[null]", "Emoji.seeded" to true),
            mapOf("Emoticon.pinned" to "broken"), mapOf("Emoticon.pinned" to """["😀"]""")
        )) assertFalse(name in admitted(mapOf(name to invalid)))
    }

    @Test fun pickerChecksCategoryMembershipAndRejectsArbitraryPathsOrText() {
        val name = "picker_recently_used"
        val fields = mapOf("Emoji.seeded" to true,
            "Emoji.pinned" to """["@img:tieba/63.png","@img:../01.png","arbitrary","😂","😂"]""",
            "Emoticon.pinned" to """["@img:tieba/63.png",":D","alien"]""")
        val expected = mapOf("Emoji.seeded" to true, "Emoji.pinned" to """["@img:tieba/63.png","😂"]""",
            "Emoticon.pinned" to """[":D"]""")
        assertEquals(expected, admitted(mapOf(name to fields))[name])
        assertEquals(expected, pack.capture(mapOf(name to fields), false)[name])
    }

    @Test fun explicitVoiceButtonIsNotResetToTheFreshInstallDefault() {
        val store = MemoryPreferences()
        assertFalse(AppPrefs(store.shared).keyboard.showVoiceInputButton.getValue())
        store.values["show_voice_input_button"] = true
        assertTrue(AppPrefs(store.shared).keyboard.showVoiceInputButton.getValue())
    }
}
