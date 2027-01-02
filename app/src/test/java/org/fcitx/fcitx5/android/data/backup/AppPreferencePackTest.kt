// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPreferencePackTest {
    private val pack = AppPreferencePack

    private fun restore(vararg rows: Pair<String, Map<String, Any>>): Map<String, Map<String, Any?>> {
        val input = rows.toMap()
        val bytes = BackupPreferenceValues.encode(input, input.mapValues { it.value.keys })
        val admitted = BackupPreferenceRules.decode(bytes, pack.rules, skipUnknown = true)
        return pack.project(pack.normalize(admitted).filterValues { it.isNotEmpty() })
    }

    @Test fun pillAndTranslationPageShareOrderButKeepSeparateDirectionsAndDetection() {
        val editor = HyPrompt.languages.reversed().joinToString(",")
        val fields = mapOf(
            "enabled" to setOf("ko", "zh", "fr"), "order" to "fr,ko,zh",
            "from" to 3, "to" to 0, "auto" to false, "recent_translation_enabled" to false,
            "editor.order" to editor, "editor.from" to 1, "editor.to" to 1, "editor.auto" to true
        )
        assertEquals(fields - "enabled" - "order", restore("hy-languages" to fields).getValue("hy-languages"))
    }

    @Test fun legacyQuickListPreservesItsPriorityAndRegainsAllLanguages() {
        val settings = restore("hy-languages" to mapOf("order" to "ko,fr")).getValue("hy-languages")
        val order = (settings.getValue("editor.order") as String).split(',')
        assertEquals(listOf("ko", "fr"), order.take(2))
        assertEquals(HyPrompt.languages.size, order.distinct().size)
    }

    @Test fun partialLanguagesRetainSupportedTagsAndAppendMissingEditorLanguages() {
        val settings = restore("hy-languages" to mapOf(
            "enabled" to setOf("ja", "zh", "unsupported"),
            "order" to "ja,ja,unknown,en,zh", "from" to 1, "to" to 2, "auto" to true,
            "editor.order" to "zh-Hant,ja,unknown", "editor.from" to -1, "editor.to" to 200
        )).getValue("hy-languages")
        assertFalse("enabled" in settings || "order" in settings)
        assertEquals(1, settings["from"])
        assertEquals(2, settings["to"])
        assertEquals(true, settings["auto"])
        assertFalse("editor.from" in settings || "editor.to" in settings)
        val order = (settings.getValue("editor.order") as String).split(',')
        assertEquals(listOf("zh-Hant","ja"), order.take(2))
        assertEquals(HyPrompt.languages.size, order.size)
        assertEquals(HyPrompt.languages.toSet(), order.toSet())
    }

    @Test fun editorInheritanceCanBeRestoredButMissingFieldsNeverClearLocalChoices() {
        val inherited = restore("hy-languages" to mapOf("editor.inherit" to true)).getValue("hy-languages")
        assertEquals(setOf("editor.from", "editor.to", "editor.auto"), inherited.keys)
        assertTrue(inherited.values.all { it == null })
        val partial = restore("hy-languages" to mapOf("auto" to true, "enabled" to setOf("en"),
            "order" to "bad,", "editor.from" to "legacy", "editor.auto" to false, "editor.inherit" to true))
        assertEquals(mapOf("auto" to true, "editor.auto" to false), partial["hy-languages"])
    }

    @Test fun onlyTheSwitchesAndPeriodsArePortable() {
        val accepted = restore(
            "auto-export" to mapOf("enabled" to false, "period" to "MONTHLY", "retention_days" to 90,
                "auto_clean" to true, "cleanup_interval_days" to 90, "cleanup_scopes" to 15),
            "release_checks" to mapOf("enabled" to true, "days" to 3),
            "power-save-settings" to mapOf("disable_animations" to false),
            "voice-quality" to mapOf("auto-punctuation" to true),
            "localsend" to mapOf("alias" to "", "nearby_allowed" to false, "save_history" to true),
            "app-language" to mapOf("app_language" to "")
        )
        assertEquals(14, accepted.values.sumOf { it.size })
        assertEquals("", accepted["localsend"]?.get("alias"))
        assertEquals("", accepted["app-language"]?.get("app_language"))
        val rejected = restore(
            "auto-export" to mapOf("enabled" to 1, "period" to "BIWEEKLY", "retention_days" to 0,
                "auto_clean" to 1, "cleanup_interval_days" to 91, "cleanup_scopes" to 16),
            "release_checks" to mapOf("days" to 5), "app-language" to mapOf("app_language" to "invalid"),
            "localsend" to mapOf("alias" to "换\n行", "save_history" to "false"),
            "voice-quality" to mapOf("neural-punctuation" to true)
        )
        assertTrue(rejected.isEmpty())
    }

    @Test fun grantsSecretsHistoryAndRuntimeMarkersNeverRestore() {
        val uri = "content://test/tree/demo"
        val result = restore(
            "auto-export" to mapOf("custom_dir" to uri, "last_run" to 42L, "cleanup_last_run" to 31L,
                "last_write_error" to "ignored", "folder_hint" to "我的备份"),
            "nearby-directory" to mapOf("label" to "ignored", "tree" to uri, "folder_hint" to "收件箱"),
            "localsend" to mapOf("enabled" to true, "hotspot_auto" to true, "alias" to "备用平板"),
            "localsend-resume" to mapOf("secret" to "ignored"),
            "received-exports" to mapOf("test" to uri),
            "hy-languages" to mapOf("history" to "ignored", "consent" to true),
            "release_checks" to mapOf("available_for" to 1732, "pending_release" to "ignored")
        )
        assertEquals(mapOf(
            "auto-export" to mapOf("folder_hint" to "我的备份"),
            "nearby-directory" to mapOf("folder_hint" to "收件箱"),
            "localsend" to mapOf("alias" to "备用平板")
        ), result)
        for (invalid in listOf(uri, "..", ".", "/sdcard", "D:\\Folder", "foo\nbar", "\u202Etest", "a".repeat(256))) {
            assertTrue(restore("auto-export" to mapOf("folder_hint" to invalid)).isEmpty())
        }
        val cleared = restore("nearby-directory" to mapOf("folder_hint" to "")).getValue("nearby-directory")
        assertEquals(setOf("folder_hint"), cleared.keys)
        assertTrue(cleared.values.single() == null)
    }
}
