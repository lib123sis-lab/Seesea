// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.theme.IsolatedCandidateTestContext
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** M-70b: a restored archive whose only keyboard setting is the legacy projection must still select the mode. */
@RunWith(AndroidJUnit4::class)
class LegacyModeRestoreInstrumentedTest {
    @Test
    fun retiredPauseDoesNotChangeCurrentSettingsOrHideUsableMode() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrumentation.targetContext)
        try {
            val tools = context.getSharedPreferences("input-tools", Context.MODE_PRIVATE)
            check(tools.edit().putString("nine_key_pinned_candidates", "23\t测试").commit())
            val values = mapOf("input-tools" to mapOf("mode" to "ENGLISH", "handwriting-pause-ms" to 1800L))
            val bytes = BackupPreferenceValues.encode(values, values.mapValues { it.value.keys })
            val plan = AndroidKeyboardSettingsRestore.plan(bytes, AndroidKeyboardSettingsRestore.Group.INPUT)
            instrumentation.runOnMainSync {
                assertEquals(1, AndroidKeyboardSettingsRestore.apply(context, plan))
            }
            assertEquals("ENGLISH", tools.getString("mode", null))
            assertEquals("23\t测试", tools.getString("nine_key_pinned_candidates", null))
            assertEquals(false, tools.contains("handwriting-pause-ms"))
        } finally { context.close() }
    }

    @Test
    fun restoredLegacyModeTakesEffectInRealStore() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = IsolatedCandidateTestContext(instrumentation.targetContext)
        try {
            instrumentation.runOnMainSync {
                val modes = context.getSharedPreferences(KeyboardModeStore.PREFS, Context.MODE_PRIVATE)
                check(modes.edit()
                    .putString(KeyboardModeStore.KEY_CURRENT, "pinyin_26")
                    .putString(KeyboardModeStore.KEY_ENABLED, "pinyin_26,pinyin_9")
                    .putString(KeyboardModeStore.KEY_ORDER, "pinyin_26,pinyin_9,handwriting,english")
                    .putBoolean(KeyboardModeStore.KEY_LEGACY_MAPPED, true)
                    .commit())

                val payload = BackupPreferenceValues.encode(
                    mapOf("input-tools" to mapOf("mode" to "HANDWRITING")),
                    mapOf("input-tools" to setOf("mode", "nine-key")),
                )
                val file = File(context.cacheDir.canonicalFile, "values.json").apply { writeBytes(payload) }
                val sha = MessageDigest.getInstance("SHA-256").digest(payload)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
                val backup = InspectedBackup(
                    BackupManifest(
                        1, BackupMetadata(context.packageName, "0.68", 1342, 0),
                        listOf(BackupModule.SETTINGS),
                        listOf(BackupEntry(BackupRoot.PREFERENCES, "values.json", payload.size.toLong(), sha)),
                    ),
                    mapOf("entries/preferences/values.json" to file),
                )

                val plan = AndroidKeyboardSettingsRestore.plan(backup)
                assertEquals(1, AndroidKeyboardSettingsRestore.apply(context, plan))
                assertEquals("handwriting", KeyboardModeStore(modes, { null }).snapshot().selectedId)
                assertEquals("HANDWRITING", context.getSharedPreferences("input-tools", Context.MODE_PRIVATE)
                    .getString("mode", null))
            }
        } finally {
            context.close()
        }
    }
}
