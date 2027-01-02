// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keycustom

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.BindingCodec
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyModes
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences

/** One source for the editor, preview and live input. The cache contains no Context or views. */
object KeyBindings {
    internal const val ENTRIES = KeyCustomStore.ENTRIES
    internal const val PROFILES = KeyCustomStore.PROFILES

    @Volatile private var cachedModes = "[]" to emptyMap<KeyRef, HandleMode>()

    private fun stored(context: Context, id: String): String? = try {
        KeyCustomStore.preferences(context).getString(id, null)
    } catch (_: ClassCastException) {
        null
    }

    private fun keyModes(context: Context): Map<KeyRef, HandleMode> {
        val raw = stored(context, KeyModes.PREF) ?: return emptyMap()
        cachedModes.let { if (it.first == raw) return it.second }
        val modes = runCatching { KeyModes.decode(raw, importing = true) }.getOrDefault(emptyMap())
        cachedModes = raw to modes
        return modes
    }

    fun handleMode(context: Context, key: KeyRef): HandleMode {
        if (HandleMode.isHandle(key)) return HandleMode.read(stored(context, key.id))
        return keyModes(context)[key] ?: HandleMode.ENABLED
    }

    @Synchronized
    fun setHandleMode(context: Context, key: KeyRef, mode: HandleMode): Boolean {
        val edit = KeyCustomStore.preferences(context).edit()
        if (HandleMode.isHandle(key)) {
            edit.putString(key.id, mode.name)
        } else {
            if (key !in KeyCatalog.modeKeys) return false
            val current = keyModes(context)
            val next = if (mode == HandleMode.ENABLED) current - key else current + (key to mode)
            val raw = runCatching { KeyModes.encode(next) }.getOrNull() ?: return false
            cachedModes = raw to next
            edit.putString(KeyModes.PREF, raw)
        }
        edit.apply()
        return true
    }

    private class Snapshot(val raw: String, val rules: Map<KeySlot, KeyBinding>) {
        val byKey = rules.entries.groupBy { it.key.key }.mapValues { (_, rows) ->
            rows.associate { it.key.gesture to it.value }
        }
        val hasTools = rules.values.any { it is KeyBinding.Tool }
    }

    @Volatile private var cached = Snapshot("", emptyMap())

    private fun snapshot(context: Context): Snapshot {
        val raw = KeyCustomStore.preferences(context).getString(KeyCustomStore.ENTRIES, "").orEmpty()
        cached.let { if (raw == it.raw) return it }
        val rules = runCatching { BindingCodec.decode(raw) }.getOrDefault(emptyMap())
        return Snapshot(raw, rules).also { cached = it }
    }

    // Project old shortcut selections into the editor. Keep one authority for the legacy
    // long-press chooser and never offer bottom-only tools to the main toolbar action picker.
    fun load(context: Context): Map<KeySlot, KeyBinding> {
        val prefs = ToolbarPreferences.preferences(context)
        val overrides = snapshot(context).rules
        return buildMap {
            for ((key, setting) in BindingCodec.liftKeys) {
                val id = prefs.getString(setting.first, setting.second) ?: continue
                if (id != setting.second && id in ToolbarLayout.LIFT_TOOLS)
                    put(KeySlot(key, KeyGesture.TAP), KeyBinding.Tool("lift:" + id))
            }
            putAll(overrides)
        }
    }
    internal fun hasTools(context: Context) = snapshot(context).hasTools

    /** A bottom shortcut can come from the original long-press menu or a saved key binding. */
    internal fun opensCompactPicker(context: Context, key: KeyRef): Boolean {
        if (key.layout == "bar" && key.id == ToolbarLayout.COMPACT_KEY) return true
        val (setting, fallback) = BindingCodec.liftKeys[key] ?: return false
        val tap = forKey(context, key)[KeyGesture.TAP] as? KeyBinding.Tool
        val id = tap?.id?.removePrefix("lift:") ?: ToolbarPreferences.preferences(context).getString(setting, fallback)
        return id == ToolbarLayout.COMPACT_ID
    }

    fun save(context: Context, map: Map<KeySlot, KeyBinding>): Boolean {
        val overrides = map.toMutableMap()
        val edit = ToolbarPreferences.preferences(context).edit()
        for ((key, setting) in BindingCodec.liftKeys) {
            val slot = KeySlot(key, KeyGesture.TAP)
            val binding = overrides[slot]
            if (binding is KeyBinding.Tool && BindingCodec.isLiftTool(key, binding.id)) {
                edit.putString(setting.first, binding.id.substring(5))
                overrides.remove(slot)
            } else {
                edit.putString(setting.first, setting.second)
            }
        }
        val raw = runCatching { BindingCodec.encode(overrides) }.getOrNull() ?: return false
        edit.apply()
        KeyCustomStore.preferences(context).edit().putString(KeyCustomStore.ENTRIES, raw).apply()
        return true
    }

    fun profiles(context: Context): Map<String, Map<KeySlot, KeyBinding>> {
        val raw = KeyCustomStore.preferences(context).getString(KeyCustomStore.PROFILES, null) ?: return emptyMap()
        return runCatching { BindingCodec.decodeProfiles(raw) }.getOrDefault(emptyMap())
    }

    fun saveProfiles(context: Context, profiles: Map<String, Map<KeySlot, KeyBinding>>): Boolean {
        val raw = runCatching { BindingCodec.encodeProfiles(profiles) }.getOrNull() ?: return false
        KeyCustomStore.preferences(context).edit().putString(KeyCustomStore.PROFILES, raw).apply()
        return true
    }

    fun tools(context: Context): Map<String, String> {
        val labels = ToolbarPreferences.toolLabels(context)
        return ToolbarPreferences.bindingTools(context).filter { it in labels }.associateWith {
            if (it == "penguin") context.getString(R.string.keymap_wave) else labels.getValue(it)
        }
    }

    /** Resolve stored and legacy bindings against the same visibility rules in both hosts.
     * Settings supplies its existing snapshot while live input avoids building label maps. */
    internal inline fun active(
        context: Context, key: KeyRef, binding: KeyBinding, visible: (String) -> Boolean
    ): Boolean = binding !is KeyBinding.Tool || visible(binding.id) ||
        (BindingCodec.isLiftTool(key, binding.id) && ToolbarPreferences.available(context, binding.id.substring(5)))

    fun forKey(context: Context, key: KeyRef): Map<KeyGesture, KeyBinding> {
        val rules = snapshot(context).byKey[key] ?: return emptyMap()
        if (rules.values.none { it is KeyBinding.Tool }) return rules
        val visible by lazy(LazyThreadSafetyMode.NONE) { ToolbarPreferences.bindingTools(context) }
        return rules.filterValues { binding ->
            active(context, key, binding) { id -> KeyCommands.available(context, id) || id in visible }
        }
    }

    fun action(binding: KeyBinding): KeyAction? = when (binding) {
        is KeyBinding.Text -> KeyAction.CommitAction(binding.value)
        is KeyBinding.Symbols -> binding.items.firstOrNull()?.let { KeyAction.CommitAction(it) }
        is KeyBinding.Tool -> when (binding.id) {
            "clipboard" -> KeyAction.ClipboardAction
            "calculator" -> KeyAction.CalculatorAction
            "voice" -> KeyAction.VoiceAction
            "link" -> KeyAction.LinkAction
            ToolbarLayout.MORE_ID -> KeyAction.StatusAreaAction
            "translation", "layout", "penguin", ToolbarLayout.INK_ID,
            ToolbarLayout.IME_SETTINGS_ID, ToolbarLayout.NIGHT_ID, ToolbarLayout.COMPACT_ID ->
                KeyAction.ToolAction(binding.id)
            else -> if (KeyCommands.valid(binding.id) ||
                binding.id.startsWith("lift:") && binding.id.substring(5) in ToolbarLayout.LIFT_TOOLS)
                KeyAction.ToolAction(binding.id) else null
        }
        is KeyBinding.Original, KeyBinding.Off -> null
    }

    internal fun clearShortcut(context: Context, left: Boolean?) {
        val key = when (left) {
            true -> KeyRef("bar", "liftL")
            false -> KeyRef("bar", "liftR")
            null -> KeyRef("handwriting", "center")
        }
        val slot = KeySlot(key, KeyGesture.TAP)
        val overrides = snapshot(context).rules
        if (slot in overrides) KeyCustomStore.preferences(context).edit()
            .putString(KeyCustomStore.ENTRIES, BindingCodec.encode(overrides - slot)).apply()
    }
}
