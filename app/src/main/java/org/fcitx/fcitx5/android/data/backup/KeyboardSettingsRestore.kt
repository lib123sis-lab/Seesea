// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore

/** Optional, single-store restore of keyboard/candidates/symbol preferences. No theme or credentials. */
object KeyboardSettingsRestore {
    class Plan internal constructor(
        internal val values: Map<String, Any>,
        internal val legacyMode: LegacyInputModeRestore.Plan?,
    )
    class Failure(val rolledBack: Boolean) : Exception(if (rolledBack) "输入设置未恢复，原设置已保留或回退。"
        else "输入设置恢复和回退未能确认，请重新打开设置检查；个人词库未修改。")

    fun decode(bytes: ByteArray, allRules: Map<String, Map<String, BackupPreferenceRules.Rule>>, keys: Set<String>): Plan {
        val decoded = BackupPreferenceRules.decode(bytes, allRules)
        val values = decoded["default"].orEmpty().filterKeys { it in keys }
        val legacyMode = LegacyInputModeRestore.plan(decoded[LegacyInputModeRestore.INPUT_TOOLS].orEmpty())
        require(values.isNotEmpty() || legacyMode != null) { "备份不含可恢复的输入设置" }
        return Plan(values.toMap(), legacyMode)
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

    fun apply(plan: Plan, store: ToolbarSettingsRestore.Store): Int {
        val incoming = plan.values
        val keys = incoming.keys
        var before: Map<String, Any> = emptyMap()
        var attempted = false
        try {
            before = store.read(keys).toMap()
            require(before.keys.all { it in keys })
            val snapshot = Json.encodeToString(Snapshot((keys - before.keys).sorted(),
                BackupPreferenceValues.encode(mapOf("default" to before), mapOf("default" to keys)).toString(Charsets.UTF_8))).toByteArray()
            require(readRollback(snapshot, keys) == keys.associateWith { before[it] })
            store.saveRollback(snapshot)
            check(store.read(keys) == before)
            attempted = true
            check(store.commit(incoming) && store.read(keys) == incoming)
            return keys.size
        } catch (_: Exception) {
            val restored = !attempted || runCatching {
                store.commit(keys.associateWith { before[it] }) && store.read(keys) == before
            }.getOrDefault(false)
            throw Failure(restored)
        }
    }
}
