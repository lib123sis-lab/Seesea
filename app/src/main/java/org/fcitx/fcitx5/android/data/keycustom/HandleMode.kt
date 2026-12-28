// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/** Visibility and touch behavior are independent of a key's configured gestures. */
enum class HandleMode {
    ENABLED, HIDDEN, OFF;

    companion object {
        internal val keys = setOf("heightHandle", "liftHandle")

        fun isHandle(key: KeyRef) = key.layout == "bar" && key.id in keys

        internal fun read(value: String?) = entries.firstOrNull { it.name == value } ?: ENABLED
    }
}

/** One portable field for the whole keyboard. A key is identified before case or label changes. */
internal object KeyModes {
    const val PREF = "key-modes"

    fun encode(modes: Map<KeyRef, HandleMode>): String {
        val rows = modes.map { (key, mode) -> listOf(key.layout, key.id, mode.name) }
        return Json.encodeToString(rows).also { require(it.length <= BindingCodec.MAX_LENGTH) }
    }

    fun decode(raw: String, importing: Boolean = false): Map<KeyRef, HandleMode> {
        require(raw.length <= BindingCodec.MAX_LENGTH)
        val rows = Json.parseToJsonElement(raw).jsonArray
        val modes = linkedMapOf<KeyRef, HandleMode>()
        val seen = hashSetOf<KeyRef>()
        for (row in rows) {
            val values = row as? JsonArray
            fun field(index: Int) = (values?.getOrNull(index) as? JsonPrimitive)?.takeIf { it.isString }?.content
            val key = KeyRef(field(0).orEmpty(), field(1).orEmpty())
            val name = field(2)
            val mode = HandleMode.entries.firstOrNull { it.name == name }
            if (values?.size != 3 || mode == null || key !in KeyCatalog.modeKeys) {
                require(importing)
                continue
            }
            if (seen.add(key)) modes[key] = mode
            else {
                require(importing)
                modes.remove(key)
            }
        }
        // An intentionally empty table resets overrides. An incompatible table must not.
        require(rows.isEmpty() || modes.isNotEmpty())
        return modes
    }

    fun importModes(raw: String) = encode(decode(raw, importing = true))
}
