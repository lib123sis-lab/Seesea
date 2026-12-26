// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.os.Looper
import android.util.AtomicFile
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore
import java.io.File

object AndroidKeyboardSettingsRestore {
    enum class Group { INPUT, APPEARANCE, CLIPBOARD }

    fun plan(backup: InspectedBackup, group: Group = Group.INPUT,
             themeNames: Set<String> = emptySet()): KeyboardSettingsRestore.Plan {
        // Validate the exact group the user selected. Missing custom themes cannot block input settings.
        return plan(AndroidToolbarSettingsRestore.readPayload(backup), group, themeNames)
    }

    internal fun plan(bytes: ByteArray, group: Group, themeNames: Set<String> = emptySet()) =
        plan(AndroidBackupRestoreRules.decode(bytes, themeNames), group)

    internal fun plan(admitted: Map<String, Map<String, Any>>, group: Group): KeyboardSettingsRestore.Plan {
        val keys = AndroidBackupPreferences.uiProviders(group).flatMap { it.managedPreferences.keys }.toSet()
        val controlRules = when (group) {
            Group.INPUT -> BackupTypingControls.inputRules
            Group.CLIPBOARD -> BackupTypingControls.clipboardRules
            Group.APPEARANCE -> emptyMap()
        }
        val selected = buildMap {
            put("default", admitted["default"].orEmpty())
            if (group == Group.INPUT) put(LegacyInputModeRestore.INPUT_TOOLS,
                admitted[LegacyInputModeRestore.INPUT_TOOLS].orEmpty())
            put(BackupTypingControls.STORE, admitted[BackupTypingControls.STORE].orEmpty().filterKeys { it in controlRules })
        }
        return KeyboardSettingsRestore.plan(selected, keys)
    }

    fun apply(context: Context, plan: KeyboardSettingsRestore.Plan, group: Group = Group.INPUT): Int {
        check(Looper.myLooper() == Looper.getMainLooper())
        val defaults = PreferenceManager.getDefaultSharedPreferences(FcitxApplication.getInstance().directBootAwareContext)
        val writes = BackupTypingControls.inputWrites(plan.controls)
        val input = LegacyInputModeRestore.INPUT_TOOLS
        val mode = plan.legacyMode
        val modeKeys = if (mode == null) emptyMap() else mapOf(
            input to setOf(LegacyInputModeRestore.LEGACY_MODE, LegacyInputModeRestore.LEGACY_NINE_KEY),
            KeyboardModeStore.PREFS to setOf(KeyboardModeStore.KEY_CURRENT, KeyboardModeStore.KEY_ENABLED,
                KeyboardModeStore.KEY_ORDER, KeyboardModeStore.KEY_LEGACY_MAPPED)
        )
        require(group == Group.INPUT || (writes.isEmpty() && mode == null))
        val prefs = (writes.keys + modeKeys.keys - "default").associateWith { name ->
            if (name == CorrectionPolicy.PREFS) CorrectionPolicy.prefs(context)
            else context.getSharedPreferences(name, Context.MODE_PRIVATE)
        }
        val count = KeyboardSettingsRestore.apply(plan, Store(context, defaults),
            prefs.mapValues { Store(context, it.value) }, writes, modeKeys) {
            // Only KeyboardModeStore selects a layout. Both its real state and the legacy
            // projection are covered by the snapshot before it can change the enabled list.
            LegacyInputModeRestore.apply(prefs.getValue(KeyboardModeStore.PREFS), prefs.getValue(input), requireNotNull(mode))
        }
        if (group == Group.CLIPBOARD) BackupTypingControls.applyClipboard(plan.controls)
        return count
    }

    private class Store(private val context: Context, private val prefs: SharedPreferences) : ToolbarSettingsRestore.Store {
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
    }
}
