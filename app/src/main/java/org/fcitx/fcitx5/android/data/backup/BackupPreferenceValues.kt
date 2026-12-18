// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/** Typed, allowlisted preference transport only. Does not apply values to a live preference store. */
object BackupPreferenceValues {
    private const val LIMIT = 2 * 1024 * 1024
    private val json = Json
    @Serializable private data class Entry(val store: String, val key: String, val type: String, val value: String)
    @Serializable private data class Document(val schemaVersion: Int, val entries: List<Entry>)

    fun encode(stores: Map<String, Map<String, *>>, allowed: Map<String, Set<String>>): ByteArray {
        val entries = buildList {
            for ((store, keys) in allowed.toSortedMap()) {
                val values = stores[store] ?: continue
                for (key in keys.sorted()) {
                    val value = values[key] ?: continue
                    val (type, text) = when (value) {
                        is String -> "string" to value
                        is Boolean -> "boolean" to value.toString()
                        is Int -> "integer" to value.toString()
                        is Long -> "long" to value.toString()
                        is Float -> { require(value.isFinite()) { "偏好值必须是有限数值" }; "float" to value.toString() }
                        is Set<*> -> {
                            require(value.size <= 4096 && value.all { it is String }) { "偏好集合不合法" }
                            "string-set" to json.encodeToString(value.map { it as String }.sorted())
                        }
                        else -> throw IllegalArgumentException("不支持的偏好值类型")
                    }
                    add(Entry(store, key, type, text))
                }
            }
        }
        val document = Document(1, entries)
        values(document, allowed)
        return json.encodeToString(document).toByteArray(Charsets.UTF_8).also {
            require(it.size <= LIMIT) { "偏好清单过大" }
        }
    }

    fun decode(bytes: ByteArray, allowed: Map<String, Set<String>>, skipUnknown: Boolean = false): Map<String, Map<String, Any>> {
        require(bytes.size <= LIMIT) { "偏好清单过大" }
        val text = try { StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }
            catch (e: Exception) { throw IllegalArgumentException("偏好清单不是合法UTF-8", e) }
        return values(json.decodeFromString<Document>(text), allowed, skipUnknown)
    }

    private fun values(document: Document, allowed: Map<String, Set<String>>, skipUnknown: Boolean = false): Map<String, Map<String, Any>> {
        require(document.schemaVersion == 1 && document.entries.size <= 2048) { "偏好清单版本或条目数不支持" }
        val result = linkedMapOf<String, MutableMap<String, Any>>()
        for (entry in document.entries) {
            require(entry.store.length in 1..128 && entry.key.length in 1..128) { "偏好条目不属于允许迁移的设置" }
            if (entry.key !in allowed[entry.store].orEmpty()) {
                // A backup written before a provider was removed can still name its settings.
                // Import must keep every remaining entry rather than fail on the retired ones.
                if (skipUnknown) continue
                throw IllegalArgumentException("偏好条目不属于允许迁移的设置")
            }
            require(entry.value.length <= 65536) { "单项偏好过大" }
            val store = result.getOrPut(entry.store) { linkedMapOf() }
            require(entry.key !in store) { "偏好清单包含重复条目" }
            val value: Any = when (entry.type) {
                "string" -> entry.value
                "boolean" -> entry.value.toBooleanStrictOrNull() ?: throw IllegalArgumentException("布尔偏好不合法")
                "integer" -> entry.value.toIntOrNull() ?: throw IllegalArgumentException("整数偏好不合法")
                "long" -> entry.value.toLongOrNull() ?: throw IllegalArgumentException("长整数偏好不合法")
                "float" -> entry.value.toFloatOrNull()?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("小数偏好不合法")
                "string-set" -> {
                    val items = json.decodeFromString<List<String>>(entry.value)
                    require(items.size <= 4096 && items.distinct().size == items.size) { "偏好集合过大或重复" }
                    items.toSet()
                }
                else -> throw IllegalArgumentException("未知偏好值类型")
            }
            store[entry.key] = value
        }
        return result
    }
}
