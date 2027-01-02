// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import org.fcitx.fcitx5.android.data.keycustom.BarBindings
import org.fcitx.fcitx5.android.data.keycustom.BindingCodec
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.keycustom.KeyModes
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import android.content.SharedPreferences
import android.os.Looper
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/** Only the live layout and key binding stores participate in portable restore. */
object AndroidToolbarSettingsRestore {
    private const val INPUT_TOOLBAR = "input-toolbar"
    private const val CUSTOM = "key_customizations"
    private val handleRule = BackupPreferenceRules.Rule(
        BackupPreferenceRules.Kind.STRING, choices = HandleMode.entries.map { it.name }.toSet()
    )
    internal val customRules = mapOf(
        KeyCustomStore.ENTRIES to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            importString = BindingCodec::importEntries, predicate = { raw -> BindingCodec.valid(raw as String) }),
        KeyModes.PREF to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            importString = KeyModes::importModes,
            predicate = { raw -> runCatching { KeyModes.decode(raw as String) }.isSuccess }),
        KeyCustomStore.PROFILES to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            importString = BindingCodec::importProfiles,
            predicate = { raw -> runCatching { BindingCodec.decodeProfiles(raw as String) }.isSuccess }),
        BarBindings.PAIR to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            predicate = { raw -> BarBindings.validPair((raw as String).split(',')) })
    ) + HandleMode.keys.associateWith { handleRule }
    private val layoutKeys = setOf("order", "grid-order", "hidden", "grid-hidden")

    private val orderRule = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, maxStringLength = 65536,
        predicate = { value ->
            val ids = runCatching { Json.decodeFromString<List<String>>(value as String) }.getOrNull()
            ids != null && ids.size <= 128 && ids.distinct().size == ids.size && ids.all(::validId)
        })
    private val hiddenRule = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING_SET, maxStringLength = 256,
        predicate = { value ->
            val ids = value as Set<*>
            ids.size <= 128 && ids.all { it is String && validId(it) }
        })
    private val boolRule = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)

    internal val storeRules = mapOf(
        CUSTOM to customRules,
        INPUT_TOOLBAR to mapOf(
            "order" to orderRule,
            "grid-order" to orderRule,
            "hidden" to hiddenRule,
            "grid-hidden" to hiddenRule,
            "autoAfterCommit" to boolRule
        ).plus(ToolbarSettingsRestore.liftRules)
    )

    class Plan internal constructor(internal val values: Map<String, Map<String, Any?>>) {
        internal val size: Int get() = values.values.sumOf { it.size }
    }

    fun plan(backup: InspectedBackup, customOnly: Boolean = false): Plan {
        return plan(readPayload(backup), customOnly)
    }

    internal fun plan(bytes: ByteArray, customOnly: Boolean = false): Plan {
        val rules = storeRules +
            (PortablePreferences.RESETS to AndroidBackupRestoreRules.extras.getValue(PortablePreferences.RESETS))
        return plan(BackupPreferenceRules.decode(bytes, rules, skipUnknown = true), customOnly)
    }

    internal fun plan(admitted: Map<String, Map<String, Any>>, customOnly: Boolean = false): Plan {
        // KeyBindings.save splits the three single-tap shortcuts into the toolbar file.
        // Put them back into the same user-facing group as the other gestures.
        val groups = buildMap {
            val shortcuts = ToolbarSettingsRestore.bindingKeys
            val tools = storeRules.getValue(INPUT_TOOLBAR).keys
            put(INPUT_TOOLBAR, if (customOnly) shortcuts else tools - shortcuts)
            if (customOnly) put(CUSTOM, customRules.keys)
        }
        val edits = groups.mapValues { (store, keys) -> selected(admitted, store, keys) }
            .filterValues { it.isNotEmpty() }
        require(edits.isNotEmpty()) { "备份不含可恢复的工具栏设置" }
        return Plan(edits)
    }

    private fun selected(admitted: Map<String, Map<String, Any>>, store: String, keys: Set<String>): Map<String, Any?> {
        val incoming = admitted[store].orEmpty().filterKeys { it in keys }
        val values = incoming.mapNotNull { (key, value) ->
            val allowed = if (key == "grid-order") ToolbarLayout.TOOLS + ToolbarLayout.MANAGER_ID else ToolbarLayout.TOOLS
            val current = when (key) {
                "order", "grid-order" -> Json.decodeFromString<List<String>>(value as String)
                    .let { ids -> ids.filter { it in allowed }.takeIf { it.isNotEmpty() || ids.isEmpty() } }
                    ?.let { Json.encodeToString(it) }
                "hidden", "grid-hidden" -> (value as Set<*>).filterIsInstance<String>()
                    .filter { it in allowed }.toSet().takeIf { it.isNotEmpty() || value.isEmpty() }
                else -> value
            }
            current?.let { key to it }
        }.toMap()
        val reset = PortablePreferences.resets(admitted, store, keys)
        return reset.associateWith { null } + values
    }

    internal fun readPayload(backup: InspectedBackup): ByteArray {
        val entry = backup.manifest.entries.single { it.root == BackupRoot.PREFERENCES }
        require(entry.path == "values.json" && entry.bytes in 1..(2L * 1024 * 1024))
        val file = requireNotNull(backup.files["entries/preferences/values.json"])
        require(file.isFile && file.canonicalFile == file.absoluteFile)
        val output = ByteArrayOutputStream()
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count <= 2 * 1024 * 1024 - output.size())
                output.write(buffer, 0, count)
            }
        }
        val bytes = output.toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        require(bytes.size.toLong() == entry.bytes && sha == entry.sha256) { "设置载荷已变化，请重新选择备份" }
        return bytes
    }

    fun apply(context: Context, plan: Plan): Int {
        check(Looper.myLooper() == Looper.getMainLooper()) { "设置恢复须在主线程串行提交" }
        val prefs = storeRules.keys.associateWith { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
        // Restored layouts already passed preflight. Mark them as migrated in the same transaction;
        // otherwise the first toolbar read would overwrite the user's restored choices with defaults.
        // Non-layout restores and ordinary legacy installs retain the existing migration behavior.
        val touched = plan.values.toMutableMap().apply {
            val layout = get(INPUT_TOOLBAR)
            if (layout != null && layout.keys.any { it in layoutKeys }) {
                // Missing tools remain available via visibleGrid. A restored explicit order
                // takes precedence over the fresh-install translation shortcut.
                val migrated = layout + ("layout-v2" to true)
                put(INPUT_TOOLBAR, if ("order" in layout || "grid-order" in layout)
                    migrated + ("hy-tool" to true) else migrated)
            }
        }
        val before = touched.mapValues { (store, values) ->
            prefs.getValue(store).all.filterKeys { it in values.keys }.mapValues { requireNotNull(it.value) }
        }
        writeRollback(context, Rollback(1,
            touched.mapValues { (_, values) -> values.keys.sorted() },
            before.mapValues { (store, values) ->
                Base64.getEncoder().encodeToString(
                    BackupPreferenceValues.encode(mapOf(store to values), mapOf(store to values.keys)))
            }))
        var written = 0
        try {
            for ((store, values) in touched) {
                check(commit(prefs.getValue(store), values)) { "工具栏设置写入失败：$store" }
                check(prefs.getValue(store).all.filterKeys { it in values.keys } == values.filterValues { it != null }) {
                    "工具栏设置写入后校验失败：$store"
                }
                written += plan.values.getValue(store).size
            }
            return written
        } catch (failure: Exception) {
            val restored = runCatching {
                for ((store, values) in touched) {
                    val rollbackValues = before.getValue(store) + (values.keys - before.getValue(store).keys)
                        .associateWith { null }
                    check(commit(prefs.getValue(store), rollbackValues))
                    check(prefs.getValue(store).all.filterKeys { it in values.keys } == before.getValue(store))
                }
                true
            }.getOrDefault(false)
            throw ToolbarSettingsRestore.Failure(restored)
        }
    }

    private fun commit(prefs: SharedPreferences, values: Map<String, Any?>): Boolean {
        val editor = prefs.edit()
        for ((key, value) in values) when (value) {
            null -> editor.remove(key)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
            else -> error("工具栏设置类型不支持：$key")
        }
        return editor.commit()
    }

    @Serializable private data class Rollback(
        val schemaVersion: Int,
        val touched: Map<String, List<String>>,
        val stores: Map<String, String>
    )

    private fun writeRollback(context: Context, rollback: Rollback) {
        val bytes = Json.encodeToString(rollback).toByteArray()
        require(bytes.size <= 2 * 1024 * 1024)
        val root = context.noBackupFilesDir.canonicalFile
        require(root.isDirectory)
        val path = File(root, "toolbar-settings-rollback.json")
        for (file in listOf(path, File(path.path + ".bak"), File(path.path + ".new")))
            require(file.absoluteFile == file.canonicalFile && (!file.exists() || file.isFile))
        val atomic = AtomicFile(path)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
        require(atomic.readFully().contentEquals(bytes)) { "本地工具栏回退记录未保存" }
    }

    private fun validId(id: String) = id.length in 1..256 && id.none { it.code < 32 || it.code == 127 }
}
