// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Explicitly selected, single-store merge. No native files, theme, clipboard or identities. */
object ToolbarSettingsRestore {
    private const val STORE = "input-toolbar"
    private val shortcut = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
        importString = { if (it == ToolbarLayout.INK_ID) "layout" else it },
        choices = ToolbarLayout.LIFT_TOOLS.toSet())
    internal val bindingKeys = setOf("lift-left", "lift-right", "ink-center")
    internal val liftRules = bindingKeys.associateWith { shortcut } + mapOf(
        "lift-portrait" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, 0L..ToolbarLayout.LIFT_PORTRAIT_DP.toLong()),
        "lift-landscape" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, 0L..ToolbarLayout.LIFT_LANDSCAPE_DP.toLong())
    )
    private val keys = liftRules.keys + setOf("order", "grid-order", "hidden", "grid-hidden", "autoAfterCommit")
    private val allowed = mapOf(STORE to keys)
    class Plan internal constructor(values: Map<String, Any>) {
        internal val values: Map<String, Any> = freeze(values)
    }
    class Failure(val rolledBack: Boolean) : Exception(if (rolledBack)
        "工具栏设置未恢复，原设置已保留或回退。" else "工具栏设置恢复和回退未能确认，请重新打开应用检查设置；个人词库未修改。")
    interface Store {
        fun read(keys: Set<String>): Map<String, Any>
        /** Must persist and verify the local rollback snapshot before the first commit. */
        fun saveRollback(bytes: ByteArray)
        /** One atomic preference-store edit. Null means remove this key only. */
        fun commit(changes: Map<String, Any?>): Boolean
    }

    fun decode(bytes: ByteArray, trustedAllowed: Map<String, Set<String>>): Plan {
        val decoded = BackupPreferenceValues.decode(bytes, trustedAllowed)
        val incoming = decoded[STORE].orEmpty()
        require(incoming.isNotEmpty() && incoming.keys.all { it in keys }) { "备份不含可恢复的工具栏设置" }
        val order = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, maxStringLength = 65536, predicate = { value ->
            val ids = Json.decodeFromString<List<String>>(value as String)
            ids.size <= 128 && ids.distinct().size == ids.size && ids.all(::validId)
        })
        fun hidden(fixed: String) = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING_SET,
            maxStringLength = 256, predicate = { value ->
                val ids = value as Set<*>
                ids.size <= 128 && ids.all { it is String && validId(it) && it != fixed }
            })
        val encoded = BackupPreferenceValues.encode(mapOf(STORE to incoming), allowed)
        val validated = BackupPreferenceRules.decode(encoded, mapOf(STORE to mapOf(
            "order" to order, "grid-order" to order, "hidden" to hidden("more"), "grid-hidden" to hidden("manager"),
            "autoAfterCommit" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)).plus(liftRules))).getValue(STORE)
        return Plan(freeze(validated))
    }

    private fun validId(id: String) = id.length in 1..256 && id.none { it.code < 32 || it.code == 127 }
    private fun freeze(values: Map<String, Any>): Map<String, Any> = java.util.Collections.unmodifiableMap(
        values.mapValues { (_, value) -> if (value is Set<*>) java.util.Collections.unmodifiableSet(value.toSet()) else value })

    @Serializable private data class Rollback(val schemaVersion: Int, val missing: List<String>, val values: String)
    private fun rollbackBytes(touched: Set<String>, before: Map<String, Any>): ByteArray =
        Json.encodeToString(Rollback(1, (touched - before.keys).sorted(),
            BackupPreferenceValues.encode(mapOf(STORE to before), allowed).toString(Charsets.UTF_8))).toByteArray(Charsets.UTF_8)

    /** Local rollback record only, never an unvalidated archive restore plan. */
    fun readRollback(bytes: ByteArray): Map<String, Any?> {
        require(bytes.size <= 2 * 1024 * 1024)
        val doc = Json.decodeFromString<Rollback>(bytes.toString(Charsets.UTF_8))
        require(doc.schemaVersion == 1 && doc.missing.distinct().size == doc.missing.size && doc.missing.all { it in keys })
        val values = BackupPreferenceValues.decode(doc.values.toByteArray(Charsets.UTF_8), allowed)[STORE].orEmpty()
        require(doc.missing.none { it in values })
        return freeze(values) + doc.missing.associateWith { null }
    }

    fun apply(plan: Plan, store: Store): Int {
        // Validate here as well: even same-module callers cannot forge an unchecked plan.
        val incoming = decode(BackupPreferenceValues.encode(mapOf(STORE to plan.values), allowed), allowed).values
        val touched = incoming.keys.toSet()
        var before: Map<String, Any> = emptyMap()
        var attempted = false
        try {
            before = freeze(store.read(touched))
            require(before.keys.all { it in touched })
            require(before.all { (key, value) -> when (key) {
                "autoAfterCommit" -> value is Boolean
                "lift-portrait", "lift-landscape" -> value is Int
                "hidden", "grid-hidden" -> value is Set<*> && value.all { it is String }
                else -> value is String
            } })
            val snapshot = rollbackBytes(touched, before)
            require(readRollback(snapshot) == touched.associateWith { before[it] })
            store.saveRollback(snapshot)
            // A listener or another settings screen may have changed a value during persistence.
            check(store.read(touched) == before)
            attempted = true
            check(store.commit(incoming))
            check(store.read(touched) == incoming)
            return touched.size
        } catch (_: Exception) {
            if (!attempted) throw Failure(true)
            val rollback = touched.associateWith { before[it] }
            val restored = runCatching { store.commit(rollback) && store.read(touched) == before }.getOrDefault(false)
            throw Failure(restored)
        }
    }
}
