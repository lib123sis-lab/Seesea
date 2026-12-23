// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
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

/**
 * Restores the three preference stores that describe the input toolbar:
 * ordering/visibility inside the keyboard toolbar, historical per-tool visibility fields, and the
 * ordering of the handwriting overflow menu. Historical fields remain in their original store.
 *
 * These stores are separate files (not the app default preferences), so every store is
 * snapshotted, written, read back and rolled back as one logical unit.
 */
object AndroidToolbarSettingsRestore {
    private const val INPUT_TOOLBAR = "input-toolbar"
    private const val VISIBILITY = LegacyToolbarVisibilitySchema.STORE
    private const val HANDWRITING = "handwriting-menu"
    private const val CUSTOM = "key_customizations"
    internal val customRules = mapOf("entries" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
        predicate = { raw ->
            val codec = org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpecs
            val entries = codec.parseTable(raw as String)
            codec.format(entries) == raw && codec.splitLegacy(entries).size <= codec.MAX_ENTRIES && entries.all { codec.validate(it) == null }
        })) + org.fcitx.fcitx5.android.data.keycustom.BarBindings.keys.associateWith { key ->
            BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
                predicate = { raw -> org.fcitx.fcitx5.android.data.keycustom.BarBindings.valid(key, raw as String) })
        }
    private val stores = listOf(INPUT_TOOLBAR, VISIBILITY, HANDWRITING, CUSTOM)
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

    private fun rulesFor(store: String): Map<String, BackupPreferenceRules.Rule> = when (store) {
        CUSTOM -> customRules
        INPUT_TOOLBAR -> mapOf(
            "order" to orderRule,
            "grid-order" to orderRule,
            "hidden" to hiddenRule,
            "grid-hidden" to hiddenRule,
            "autoAfterCommit" to boolRule
        ).plus(ToolbarSettingsRestore.liftRules)
        VISIBILITY -> LegacyToolbarVisibilitySchema.KEYS.associateWith { boolRule }
        HANDWRITING -> mapOf("order" to orderRule, "hidden" to hiddenRule)
        else -> error("未知工具栏设置存储：$store")
    }

    class Plan internal constructor(internal val values: Map<String, Map<String, Any>>) {
        internal val size: Int get() = values.values.sumOf { it.size }
    }

    fun plan(backup: InspectedBackup, customOnly: Boolean = false): Plan {
        val bytes = readPayload(backup)
        val allowed = AndroidBackupPreferences.allowedKeys()
        val decoded = BackupPreferenceValues.decode(bytes, allowed, skipUnknown = true)
        val values = linkedMapOf<String, Map<String, Any>>()
        for (store in stores) {
            if ((store == CUSTOM) != customOnly) continue
            val incoming = decoded[store].orEmpty()
            if (incoming.isEmpty()) continue
            val rules = rulesFor(store)
            require(incoming.keys.all { it in rules.keys }) { "备份包含未知的工具栏设置项：$store" }
            val encoded = BackupPreferenceValues.encode(mapOf(store to incoming), mapOf(store to rules.keys))
            values[store] = BackupPreferenceRules.decode(encoded, mapOf(store to rules)).getValue(store)
        }
        require(values.isNotEmpty()) { "备份不含可恢复的工具栏设置" }
        return Plan(values)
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
        val prefs = stores.associateWith { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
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
                check(prefs.getValue(store).all.filterKeys { it in values.keys } == values) {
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
