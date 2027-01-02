// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout

data class KeyRef(val layout: String, val id: String)
data class KeySlot(val key: KeyRef, val gesture: KeyGesture) {
    /** Handle drags always resize. Only stationary presses can be rebound. */
    fun isHeightDrag() = HandleMode.isHandle(key) && gesture.tapCount == 0 && gesture != KeyGesture.HOLD
}
sealed interface KeyBinding {
    data class Text(val value: String) : KeyBinding
    data class Tool(val id: String) : KeyBinding
    data class Symbols(val items: List<String>) : KeyBinding
    /** A reference to the native gesture, never another user binding. */
    data class Original(val gesture: KeyGesture) : KeyBinding
    data object Off : KeyBinding
}

/**
 * Keep the same preference key for both codecs: restoring an old backup must also replace newer
 * overrides. Prefix the JSON so a legal legacy key (including '[') is unambiguous. Each row is
 * [layout, key, gesture, opcode, ...arguments]. Blank text, commas and emoji survive round trips.
 */
internal object BindingCodec {
    private const val PREFIX = "v2\n"
    // Whole preference budget shared by saved layouts and backup transport, not a phrase limit.
    const val MAX_LENGTH = 65536
    private val validLayouts = KeyboardMode.compatible.map { it.id }.toSet() + setOf("bar", "numbers", "symbols")
    private val supported = ToolbarLayout.TOOLS.toSet() + ToolbarLayout.MORE_ID
    // No longer selectable. Keep these in older backups as inactive records, never as executable IDs.
    private val historical = setOf("picker", "handwriting", "pair", "typing", "symbols", "theme")
    val liftKeys = mapOf(
        KeyRef("bar", "liftL") to ("lift-left" to "clipboard"),
        KeyRef("bar", "liftR") to ("lift-right" to "voice"),
        KeyRef("handwriting", "center") to ("ink-center" to "voice")
    )

    fun isLiftTool(key: KeyRef, id: String) =
        key in liftKeys && id.startsWith("lift:") && id.substring(5) in ToolbarLayout.LIFT_TOOLS

    fun encode(rules: Map<KeySlot, KeyBinding>): String {
        val rows = rules.map { (slot, action) ->
            val args = when (action) {
                is KeyBinding.Text -> listOf("text", action.value)
                is KeyBinding.Tool -> listOf("tool", action.id)
                is KeyBinding.Original -> listOf("original", action.gesture.name)
                is KeyBinding.Symbols -> listOf("symbols") + action.items
                KeyBinding.Off -> listOf("off")
            }
            listOf(slot.key.layout, slot.key.id, slot.gesture.name) + args
        }
        return (PREFIX + Json.encodeToString(rows)).also { require(decode(it) == rules) }
    }

    fun decode(raw: String): Map<KeySlot, KeyBinding> {
        require(raw.length <= MAX_LENGTH)
        if (!raw.startsWith(PREFIX)) return migrate(raw)
        val rows = Json.decodeFromString<List<List<String>>>(raw.substring(PREFIX.length))
        val result = linkedMapOf<KeySlot, KeyBinding>()
        for (row in rows) {
            val (slot, action) = decodeRow(row)
            require(result.put(slot, action) == null)
        }
        return result
    }

    private fun decodeRow(row: List<String>): Pair<KeySlot, KeyBinding> {
        require(row.size in 4..16 && row[0] in validLayouts)
        require(row[1].length in 1..64 && row[1].none(Char::isISOControl))
        val slot = KeySlot(KeyRef(row[0], row[1]), KeyGesture.valueOf(row[2]))
        val args = row.drop(4)
        val action = when (row[3]) {
            "text" -> KeyBinding.Text(args.single().also { require(it.isNotEmpty()) })
            "tool" -> KeyBinding.Tool(when (val id = args.single()) {
                ToolbarLayout.INK_ID -> "layout"
                "lift:ink-mode" -> "lift:layout"
                else -> id
            }.also {
                require(it in supported || it in historical || isLiftTool(slot.key, it) || KeyCommands.valid(it))
            })
            "original" -> KeyBinding.Original(KeyGesture.valueOf(args.single()).also { require(it !is KeyGesture.Multi) })
            "symbols" -> KeyBinding.Symbols(args.also {
                require(it.isNotEmpty() && it.all { symbol -> symbol.length in 1..32 })
            })
            "off" -> KeyBinding.Off.also { require(args.isEmpty()) }
            else -> error("Unknown key action")
        }
        return slot to action
    }

    /** The archive can contain obsolete actions. Keep strict local decoding and only import
     * supported actions, including valid keyboard destinations currently disabled on this device. */
    fun importEntries(raw: String): String? {
        require(raw.length <= MAX_LENGTH)
        val result = linkedMapOf<KeySlot, KeyBinding>()
        if (raw.startsWith(PREFIX)) {
            val rows = Json.parseToJsonElement(raw.substring(PREFIX.length)).jsonArray
            val seen = hashSetOf<KeySlot>()
            for (item in rows) {
                val (slot, action) = try { decodeRow(Json.decodeFromJsonElement<List<String>>(item)) }
                    catch (_: Exception) { continue }
                if (action is KeyBinding.Tool && action.id in historical) continue
                if (seen.add(slot)) result[slot] = action else result.remove(slot)
            }
        } else {
            // Keep explicit layout overrides ahead of shared records during legacy migration.
            val valid = KeyCustomSpecs.parseTable(raw).filter { KeyCustomSpecs.validate(it) == null }
            result.putAll(migrate(KeyCustomSpecs.format(valid)).filterValues { action ->
                action !is KeyBinding.Tool || action.id in supported || KeyCommands.valid(action.id)
            })
        }
        return result.takeIf { it.isNotEmpty() }?.let(::encode)
    }

    fun importProfiles(raw: String): String? {
        require(raw.length <= MAX_LENGTH)
        val profiles = Json.parseToJsonElement(raw).jsonObject
        require(profiles.size <= 12)
        val valid = buildMap {
            for ((name, value) in profiles) {
                if (name.isBlank() || name.length > 32 || name.any(Char::isISOControl)) continue
                val entries = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                val filtered = try { importEntries(entries) } catch (_: Exception) { continue }
                // An intentionally named, empty profile is a valid way to keep the stock layout.
                if (filtered != null) put(name, filtered)
                else if (entries == PREFIX + "[]" || entries.isEmpty()) put(name, entries)
            }
        }
        return valid.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }
    }

    fun valid(raw: String): Boolean = runCatching { decode(raw) }.isSuccess

    fun encodeProfiles(profiles: Map<String, Map<KeySlot, KeyBinding>>): String =
        Json.encodeToString(profiles.mapValues { encode(it.value) }).also { require(decodeProfiles(it) == profiles) }

    fun decodeProfiles(raw: String): Map<String, Map<KeySlot, KeyBinding>> {
        require(raw.length <= MAX_LENGTH)
        val stored = Json.decodeFromString<Map<String, String>>(raw)
        require(stored.size <= 12 && stored.keys.all { it.isNotBlank() && it.length <= 32 && it.none(Char::isISOControl) })
        return stored.mapValues { decode(it.value) }
    }

    private fun migrate(raw: String): Map<KeySlot, KeyBinding> {
        if (raw.isEmpty()) return emptyMap()
        val legacy = KeyCustomSpecs.parseTable(raw)
        require(KeyCustomSpecs.format(legacy) == raw)
        val split = KeyCustomSpecs.splitLegacy(legacy)
        require(split.size <= KeyCustomSpecs.MAX_ENTRIES)
        return buildMap {
            for (rule in split) {
                require(KeyCustomSpecs.validate(rule) == null)
                val name = rule.key.trim().lowercase()
                val id = when {
                    rule.layout == KeyLayout.NINE && name == "01" -> "n1"
                    rule.layout == KeyLayout.NINE && name.length == 1 && name[0] in '1'..'9' -> "n$name"
                    name == "." -> "dot"
                    name == "," -> "comma"
                    else -> name
                }
                val key = KeyRef(requireNotNull(rule.layout.modeId), id)
                if (rule.popup.isNotEmpty()) put(KeySlot(key, KeyGesture.HOLD), KeyBinding.Symbols(rule.popup))
                val action = rule.doubleTapText?.let { KeyBinding.Text(it) }
                    ?: rule.doubleTapAction?.let { KeyBinding.Tool(if (it == "status") "more" else it) }
                if (action != null) put(KeySlot(key, KeyGesture.DOUBLE), action)
            }
        }
    }
}
