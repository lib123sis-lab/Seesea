// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore

/** Restore a selected preference group, including the keyboard layout and its legacy projection. */
object KeyboardSettingsRestore {
    class Plan internal constructor(
        internal val values: Map<String, Any>,
        internal val legacyMode: LegacyInputModeRestore.Plan?,
        internal val controls: Map<String, Any> = emptyMap(),
        internal val portable: Map<String, Map<String, Any>> = emptyMap(),
        internal val reset: Set<String> = emptySet(),
    )
    class Failure(val rolledBack: Boolean) : Exception(if (rolledBack) "输入设置未恢复，原设置已保留或回退。"
        else "输入设置恢复和回退未能确认，请重新打开设置检查；个人词库未修改。")

    fun decode(bytes: ByteArray, allRules: Map<String, Map<String, BackupPreferenceRules.Rule>>, keys: Set<String>): Plan =
        plan(BackupPreferenceRules.decode(bytes, allRules), keys)

    internal fun plan(decoded: Map<String, Map<String, Any>>, keys: Set<String>,
                      portable: Map<String, Map<String, Any>> = emptyMap()): Plan {
        val values = decoded["default"].orEmpty().filterKeys { it in keys }
        val tools = decoded[LegacyInputModeRestore.INPUT_TOOLS].orEmpty()
        val legacyMode = if (org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.PREFS in portable) null
            else LegacyInputModeRestore.plan(tools)
        val controls = decoded[BackupTypingControls.STORE].orEmpty()
        val reset = PortablePreferences.resets(decoded, "default", keys)
        require(values.isNotEmpty() || legacyMode != null || controls.isNotEmpty() || portable.isNotEmpty() || reset.isNotEmpty()) {
            "备份不含可恢复的输入设置"
        }
        return Plan(values.toMap(), legacyMode, controls, portable, reset)
    }

    @Serializable private data class Snapshot(val missing: List<String>, val values: String)
    fun readRollback(bytes: ByteArray, keys: Set<String>): Map<String, Any?> {
        require(bytes.size <= 2 * 1024 * 1024)
        val snapshot = Json.decodeFromString<Snapshot>(bytes.toString(Charsets.UTF_8))
        require(snapshot.missing.distinct().size == snapshot.missing.size && snapshot.missing.all { it in keys })
        val values = BackupPreferenceValues.decode(snapshot.values.toByteArray(), mapOf("default" to keys))["default"].orEmpty()
        require(snapshot.missing.none { it in values })
        return values + snapshot.missing.associateWith { null }
    }

    internal fun apply(
        plan: Plan,
        store: ToolbarSettingsRestore.Store,
        additional: Map<String, ToolbarSettingsRestore.Store> = emptyMap(),
        writes: Map<String, Map<String, Any?>> = emptyMap(),
        modeKeys: Map<String, Set<String>> = emptyMap(),
        selectMode: () -> Boolean = { true }
    ): Int {
        val stores = additional + ("default" to store)
        val incoming = writes + ("default" to (plan.reset.associateWith { null } + plan.values + writes["default"].orEmpty()))
        val touched = (incoming.keys + modeKeys.keys).associateWith {
            incoming[it].orEmpty().keys + modeKeys[it].orEmpty()
        }.filterValues { it.isNotEmpty() }
        val before = linkedMapOf<String, Map<String, Any?>>()
        val attempted = linkedSetOf<String>()
        try {
            val snapshots = touched.mapValues { (name, keys) ->
                val original = stores.getValue(name).read(keys)
                require(original.keys.all { it in keys })
                before[name] = keys.associateWith { original[it] }
                val snapshot = Json.encodeToString(Snapshot((keys - original.keys).sorted(),
                    BackupPreferenceValues.encode(mapOf("default" to original), mapOf("default" to keys)).decodeToString()))
                require(readRollback(snapshot.toByteArray(), keys) == before[name])
                snapshot
            }
            // Keep the original one-store format when the archive did not touch any other store.
            val bytes = if (snapshots.keys == setOf("default")) snapshots.getValue("default").toByteArray()
                else Json.encodeToString(snapshots).toByteArray()
            require(bytes.size <= 2 * 1024 * 1024)
            store.saveRollback(bytes)
            for ((name, keys) in touched) {
                check(stores.getValue(name).read(keys) == before.getValue(name).filterValues { it != null })
            }
            for ((name, values) in incoming) {
                if (values.isEmpty()) continue
                attempted.add(name)
                val target = stores.getValue(name)
                check(target.commit(values) && target.read(values.keys) == values.filterValues { it != null })
            }
            if (plan.legacyMode != null) {
                attempted.addAll(modeKeys.keys)
                check(selectMode())
            }
            return plan.values.size + plan.reset.size + plan.controls.size + plan.portable.values.sumOf { it.size } +
                (if (plan.legacyMode == null) 0 else 1)
        } catch (_: Exception) {
            var restored = true
            for (name in attempted.toList().asReversed()) {
                val saved = before.getValue(name)
                val target = stores.getValue(name)
                if (!runCatching {
                    target.commit(saved) && target.read(saved.keys) == saved.filterValues { it != null }
                }.getOrDefault(false)) restored = false
            }
            throw Failure(restored)
        }
    }
}
