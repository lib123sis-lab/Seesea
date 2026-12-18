// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore
import java.io.File

object AndroidKeyboardSettingsRestore {
    enum class Group { INPUT, APPEARANCE, CLIPBOARD }

    private fun rules(group: Group, themeNames: Set<String> = emptySet()) = AppPrefs.getInstance().let { prefs ->
        val providers = when (group) {
            Group.INPUT -> listOf(prefs.keyboard, prefs.candidates, prefs.symbols, prefs.personal, prefs.advanced)
            Group.APPEARANCE -> listOf(ThemeManager.prefs)
            Group.CLIPBOARD -> listOf(prefs.clipboard)
        }
        AndroidBackupRestoreRules.rules(providers.flatMap { it.managedPreferences.values },
            providers.flatMap { it.managedPreferencesUi }, ThemeManager.getAllThemes().map { it.name }.toSet() + themeNames)
    }

    fun plan(backup: InspectedBackup, group: Group = Group.INPUT,
             themeNames: Set<String> = emptySet()): KeyboardSettingsRestore.Plan {
        // Validate the exact group the user selected. Missing custom themes cannot block input settings.
        val all = rules(group, themeNames)
        val selected = buildMap {
            put("default", all.getValue("default"))
            if (group == Group.INPUT) put("input-tools", all.getValue("input-tools").filterKeys {
                it == "mode" || it == "nine-key"
            })
        }
        val allowed = selected.mapValues { it.value.keys }
        val raw = AndroidToolbarSettingsRestore.readPayload(backup)
        val values = BackupPreferenceValues.decode(raw, allowed, skipUnknown = true)
        return KeyboardSettingsRestore.decode(BackupPreferenceValues.encode(values, allowed), selected,
            allowed.getValue("default"))
    }

    fun apply(context: Context, plan: KeyboardSettingsRestore.Plan, group: Group = Group.INPUT): Int {
        check(Looper.myLooper() == Looper.getMainLooper())
        var restored = 0
        if (plan.values.isNotEmpty()) {
            val allowed = rules(group).getValue("default")
            val validated = KeyboardSettingsRestore.decode(
                BackupPreferenceValues.encode(mapOf("default" to plan.values), mapOf("default" to allowed.keys)),
                mapOf("default" to allowed), allowed.keys)
            val prefs = PreferenceManager.getDefaultSharedPreferences(FcitxApplication.getInstance().directBootAwareContext)
            restored = KeyboardSettingsRestore.apply(validated, object : ToolbarSettingsRestore.Store {
                override fun read(keys: Set<String>) = prefs.all.filterKeys { it in keys }.mapValues { requireNotNull(it.value) }
                override fun saveRollback(bytes: ByteArray) {
                    val root = context.noBackupFilesDir.canonicalFile
                    val path = File(root, "keyboard-settings-rollback.json")
                    for (file in listOf(path, File(path.path + ".bak"), File(path.path + ".new")))
                        require(file.canonicalFile == file.absoluteFile && (!file.exists() || file.isFile))
                    val atomic = AtomicFile(path)
                    val stream = atomic.startWrite()
                    try { stream.write(bytes); stream.fd.sync(); atomic.finishWrite(stream) }
                    catch (e: Exception) { atomic.failWrite(stream); throw e }
                    check(atomic.readFully().contentEquals(bytes))
                }
                override fun commit(changes: Map<String, Any?>): Boolean {
                    val edit = prefs.edit()
                    for ((key, value) in changes) when (value) {
                        null -> edit.remove(key)
                        is Boolean -> edit.putBoolean(key, value)
                        is Int -> edit.putInt(key, value)
                        is Float -> edit.putFloat(key, value)
                        is String -> edit.putString(key, value)
                        else -> error("输入设置类型不支持")
                    }
                    return edit.commit()
                }
            })
        }
        val legacyMode = plan.legacyMode ?: return restored
        // M-70b: `language-page-keyboards` is not part of the archive. Translate the old
        // `input-tools.mode` projection through the single mode-store writer so a restored
        // keyboard/candidate backup also restores the selected layout.
        val modes = context.getSharedPreferences(KeyboardModeStore.PREFS, Context.MODE_PRIVATE)
        val inputTools = context.getSharedPreferences(LegacyInputModeRestore.INPUT_TOOLS, Context.MODE_PRIVATE)
        check(LegacyInputModeRestore.apply(modes, inputTools, legacyMode)) { "备份输入模式写入失败" }
        Log.i("BackupRestore", "legacy input mode restored=${legacyMode.modeId}")
        return restored + 1
    }
}
