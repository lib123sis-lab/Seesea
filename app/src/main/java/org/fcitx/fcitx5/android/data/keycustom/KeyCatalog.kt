// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture.*
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.SwipeSymbolDirection
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow
import org.fcitx.fcitx5.android.input.keyboard.KeyCustomizer
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keyboard.NumberKeyboard
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.input.modes.SeeseaKeyboard
import org.fcitx.fcitx5.android.input.picker.PickerData
import org.fcitx.fcitx5.android.input.popup.PopupPreset
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences

/** Editor and defaults index use the very same key identities as the input surfaces. */
object KeyCatalog {
    fun layouts(
        context: Context, enabled: List<String> = KeyboardModeStore.of(context).snapshot().enabledIds
    ): Map<String, String> = buildMap {
        enabled.forEach { id ->
            SeeseaKeyboard.ofId(id)?.let { put(id, context.getString(it.labelRes)) }
        }
        put("numbers", context.getString(R.string.keymap_digits))
        put("symbols", context.getString(R.string.keymap_symbols))
        put("bar", context.getString(R.string.keymap_bar))
    }

    private val direct by lazy {
        KeyboardMode.compatible.filter { it.direct }.associate { it.id to TextKeyboard.directRows(it) }
    }
    private fun definitions(layout: String): List<List<KeyDef>> = when (layout) {
        "numbers" -> NumberKeyboard.Layout
        "pinyin_9" -> NineKeySentenceKeyboard.Layout
        "symbols", "bar", "handwriting" -> emptyList()
        else -> direct[layout] ?: TextKeyboard.Layout
    }

    private val symbols by lazy {
        PickerData.Symbol.flatMap { it.second.toList() }.filter { it.isNotEmpty() }.distinct()
    }
    private val symbolBottom = listOf("abc", "comma", "numbers", "face", "space", "dot", "back", "enter")

    private val pad = listOf("world", "center", "back")
    private val strip = listOf("dots", "words", "expand")
    private val lift = listOf("liftL", "liftR")

    /** All bindable keys including layouts, number rows and tools currently hidden in settings.
     *  The two handles keep their original, independent preference names. */
    internal val modeKeys: Set<KeyRef> by lazy {
        buildSet {
            addAll(indexed.keys)
            add(KeyRef("pinyin_9", "side"))
            pad.forEach { add(KeyRef("handwriting", it)) }
            (strip + lift).forEach { add(KeyRef("bar", it)) }
            (ToolbarLayout.TOOLS + ToolbarLayout.MORE_ID).forEach { add(KeyRef("bar", "t-$it")) }
            (symbols + symbolBottom).forEach { add(KeyRef("symbols", it)) }
        }
    }

    internal fun previewRows(layout: String): List<List<KeyDef>> {
        val body = definitions(layout)
        return if (layout !in setOf("numbers", "pinyin_9", "symbols", "handwriting") &&
            AppPrefs.getInstance().keyboard.showNumberRow.getValue()) NumberRow.Layout + body else body
    }

    fun rows(
        context: Context, layout: String, tools: Set<String>? = null
    ): List<List<KeyRef>> {
        fun row(ids: List<String>) = ids.map { KeyRef(layout, it) }
        return when (layout) {
            "handwriting" -> listOf(row(pad))
            "bar" -> listOf(
                row(strip),
                row((tools ?: KeyBindings.tools(context).keys).map { "t-" + it }),
                row(lift),
                row(listOf("heightHandle", "liftHandle"))
            )
            "symbols" -> symbols.chunked(8).map(::row) + listOf(row(symbolBottom))
            else -> {
                val body = previewRows(layout).map { defs ->
                    row(defs.mapNotNull { KeyCustomizer.keyId(it, layout) })
                }
                when {
                    layout == "pinyin_9" -> body.mapIndexed { index, keys ->
                        if (index == 0) listOf(KeyRef(layout, "side")) + keys else keys
                    }
                    else -> body
                }
            }
        }
    }

    private val indexed by lazy {
        val map = HashMap<KeyRef, KeyDef>()
        for (id in KeyLayout.entries.mapNotNull { it.modeId } + "numbers") {
            val rows = if (id == "numbers" || id == "pinyin_9") definitions(id)
                else NumberRow.Layout + definitions(id)
            for (row in rows) for (def in row) {
                KeyCustomizer.keyId(def, id)?.let { map[KeyRef(id, it)] = def }
            }
        }
        map
    }

    fun symbols(key: KeyRef): List<String> {
        if (key.layout == "symbols" && key.id in symbols) return PopupPreset[key.id].orEmpty().toList()
        val popup = indexed[key]?.popup?.filterIsInstance<KeyDef.Popup.Keyboard>()?.firstOrNull()
            ?: return emptyList()
        return (popup.keys ?: PopupPreset[key.id] ?: PopupPreset[popup.label]).orEmpty().toList()
    }

    private val keyLabels = mapOf(
        "space" to R.string.keymap_space, "world" to R.string.keymap_world,
        "back" to R.string.keymap_back, "caps" to R.string.keymap_caps, "enter" to R.string.keymap_enter,
        "comma" to R.string.keymap_comma, "dot" to R.string.keymap_dot, "face" to R.string.keymap_face,
        "numbers" to R.string.keymap_digits, "symbols" to R.string.keymap_symbols, "abc" to R.string.keymap_letter,
        "side" to R.string.keymap_side, "words" to R.string.keymap_words, "dots" to R.string.keymap_dots,
        "expand" to R.string.keymap_expand, "center" to R.string.keymap_center,
        "liftL" to R.string.keymap_lift_l, "liftR" to R.string.keymap_lift_r,
        "heightHandle" to R.string.key_ext_height_handle, "liftHandle" to R.string.key_ext_lift_handle
    )
    private val shortTools = mapOf(
        "layout" to R.string.keymap_layout, "more" to R.string.keymap_more,
        "penguin" to R.string.keymap_theme, "ink-mode" to R.string.keymap_ink_toggle,
        "clipboard" to R.string.keymap_clip, "calculator" to R.string.keymap_calculator,
        "translation" to R.string.keymap_translation, "voice" to R.string.keymap_voice,
        "link" to R.string.keymap_link,
        ToolbarLayout.IME_SETTINGS_ID to R.string.keymap_action_settings, "night" to R.string.toolbar_day_night,
        ToolbarLayout.COMPACT_ID to R.string.compact_keyboard
    )
    private fun digitRow(key: KeyRef) = key.id.length == 4 && key.id.startsWith("num") && key.id.last().isDigit()

    fun label(context: Context, key: KeyRef): String {
        keyLabels[key.id]?.let { return context.getString(it) }
        if (digitRow(key)) return context.getString(R.string.keymap_number_row, key.id.last().toString())
        if (key.id.startsWith("t-")) {
            val id = key.id.substring(2)
            return ToolbarPreferences.toolLabels(context)[id] ?: id
        }
        return face(context, key)
    }

    fun face(context: Context, key: KeyRef): String = when (val id = key.id) {
        "space" -> "␣"
        "world" -> "🌐"
        "back" -> "⌫"
        "enter" -> "↵"
        "caps" -> "⇧"
        "numbers" -> "?123"
        "symbols" -> "!?#"
        "abc" -> "ABC"
        "face" -> "☺"
        "comma" -> if (key.layout in listOf("english", "numbers", "symbols")) "," else "，"
        "dot" -> if (key.layout in listOf("english", "numbers", "symbols")) "." else "。"
        "dots" -> "⋮"
        "expand" -> "⌄"
        "words" -> context.getString(R.string.keymap_words)
        "side" -> "；…"
        "center", "liftL", "liftR" -> shortcut(context, key)
        "n1" -> context.getString(R.string.keymap_word)
        "t-more" -> "⊞"
        else -> when {
            digitRow(key) -> id.last().toString()
            id.startsWith("t-") -> shortTools[id.substring(2)]?.let { context.getString(it) } ?: id
            key.layout == "pinyin_9" -> (indexed[key]?.appearance as? KeyDef.Appearance.Text)?.displayText ?: id
            else -> id
        }
    }

    private fun shortcut(context: Context, key: KeyRef): String {
        val labels = LiftTools.labels(context)
        val id = if (key.id == "center") LiftTools.inkShortcut(context, labels.keys)
            else LiftTools.selected(context, key.id == "liftL", labels.keys)
        return shortTools[id]?.let { context.getString(it) } ?: labels[id].orEmpty()
    }

    fun gestures(key: KeyRef) = if (KeyDefaults.canSlideToClear(key))
        KeyGesture.entries.toList() else KeyGesture.entries.filterNot { it == STAY }

    fun gesture(context: Context, g: KeyGesture): String {
        val res = when (g) {
            TAP -> R.string.keymap_tap
            HOLD -> R.string.keymap_hold
            DOUBLE -> R.string.keymap_double
            UP -> R.string.keymap_up
            DOWN -> R.string.keymap_down
            LEFT -> R.string.keymap_left
            RIGHT -> R.string.keymap_right
            STAY -> R.string.keymap_stay
            UP_LEFT -> R.string.keymap_up_left
            UP_RIGHT -> R.string.keymap_up_right
            DOWN_LEFT -> R.string.keymap_down_left
            DOWN_RIGHT -> R.string.keymap_down_right
            is Multi -> return context.getString(R.string.key_ext_taps, g.tapCount)
        }
        return context.getString(res)
    }

    fun default(context: Context, key: KeyRef, g: KeyGesture): String {
        if (HandleMode.isHandle(key)) return ""
        val id = key.id
        fun str(res: Int) = context.getString(res)
        val ink = key.layout == "handwriting"
        val nine = key.layout == "pinyin_9"
        val mini = key.layout == "numbers" || key.layout == "symbols"
        if (g == HOLD && KeyBindings.opensCompactPicker(context, key)) return str(R.string.compact_keyboard)
        if (g == HOLD) symbols(key).takeIf { it.isNotEmpty() }?.let { return it.joinToString("  ") }
        val action = when (g) {
            TAP -> when (id) {
                "space" -> if (mini) R.string.keymap_space else R.string.keymap_space_action
                "world" -> R.string.keymap_next
                "enter" -> R.string.keymap_return_action
                "back" -> if (ink) R.string.keymap_remove_stroke else R.string.keymap_delete
                "caps" -> R.string.keymap_case_toggle
                "face" -> if (nine) R.string.keymap_context_key else R.string.keymap_face
                "side" -> R.string.keymap_choose_symbol
                "numbers", "abc", "symbols" -> return label(context, key)
                "dots" -> R.string.keymap_show_tools
                "words" -> R.string.keymap_select
                "expand", "n1" -> R.string.keymap_open_candidates
                "t-penguin" -> R.string.keymap_wave
                "liftL" -> R.string.keymap_clip
                "liftR", "center" -> R.string.keymap_voice
                else -> return when {
                    id.startsWith("t-") -> label(context, key)
                    nine && id.startsWith("n") -> context.getString(R.string.keymap_input, id.last().toString())
                    else -> context.getString(R.string.keymap_input, face(context, key))
                }
            }
            HOLD -> when (id) {
                "world" -> R.string.keymap_picker
                "back" -> when {
                    nine -> R.string.keymap_clear
                    ink -> R.string.keymap_repeat_ink
                    else -> R.string.keymap_undo_repeat
                }
                "caps" -> R.string.keymap_upper
                "comma" -> if (!mini && !nine) R.string.keymap_face else null
                "enter" -> R.string.keymap_send
                "side" -> R.string.keymap_symbols
                "liftL", "liftR", "center" -> R.string.keymap_shortcut
                "dots", "t-more" -> R.string.keymap_handwriting
                "words" -> R.string.keymap_word_menu
                "t-layout" -> R.string.keymap_pair
                "t-ink-mode" -> R.string.keymap_typing
                "t-night" -> R.string.keymap_choose_appearance
                else -> null
            }
            DOUBLE -> when (id) {
                "caps" -> R.string.keymap_upper
                "t-penguin" -> R.string.keymap_headphones
                else -> null
            }
            UP, DOWN -> {
                val definition = indexed[key]
                val direction = AppPrefs.getInstance().keyboard.swipeSymbolDirection.getValue()
                if (definition?.behaviors?.any { it is KeyDef.Behavior.Swipe } == true &&
                    direction == (if (g == UP) SwipeSymbolDirection.Up else SwipeSymbolDirection.Down)) {
                    val face = definition.appearance as? KeyDef.Appearance.AltText
                    if (face != null) return context.getString(R.string.keymap_input, face.altText)
                }
                when {
                    id == "dots" && g == UP -> R.string.keymap_slide_tools
                    id == "space" && g == UP -> R.string.keymap_voice
                    id == "expand" && g == DOWN -> R.string.keymap_hide
                    id == "side" -> R.string.keymap_scroll
                    else -> null
                }
            }
            LEFT, RIGHT -> when (id) {
                "space" -> if (!KeyDefaults.fullSpace(key)) null else if (g == LEFT) R.string.keymap_move_left else R.string.keymap_move_right
                "words" -> if (g == LEFT) R.string.keymap_next_page else R.string.keymap_prev_page
                "back" -> when {
                    ink && g == LEFT -> R.string.keymap_clear_ink
                    ink || nine -> null
                    g == LEFT -> R.string.keymap_left_delete
                    else -> R.string.keymap_right_delete
                }
                else -> null
            }
            STAY -> if (KeyDefaults.canSlideToClear(key)) R.string.keymap_clear else null
            UP_LEFT, UP_RIGHT, DOWN_LEFT, DOWN_RIGHT, is Multi -> null
        }
        return action?.let(::str).orEmpty()
    }

    // Keep list rows and accessibility labels short. The editor and actual commit use the full value.
    internal fun textSummary(value: String): String {
        val end = if (value.length > 48 && value[47].isHighSurrogate()) 47 else minOf(48, value.length)
        val label = value.substring(0, end).replace('\n', ' ').replace('\r', ' ')
        return if (end < value.length) "$label…" else label
    }

    fun describe(context: Context, slot: KeySlot, binding: KeyBinding?): String = when (binding) {
        null -> if (slot.gesture == TAP && slot.key.id in listOf("liftL","liftR","center"))
            shortcut(context, slot.key) else default(context, slot.key, slot.gesture)
        is KeyBinding.Original -> default(context, slot.key, binding.gesture)
        is KeyBinding.Text -> context.getString(R.string.keymap_input, textSummary(binding.value))
        is KeyBinding.Symbols -> binding.items.joinToString("  ")
        is KeyBinding.Tool -> KeyCommands.label(context, binding.id)
            ?: (if (BindingCodec.isLiftTool(slot.key, binding.id))
                LiftTools.labels(context)[binding.id.substring(5)] else KeyBindings.tools(context)[binding.id])
            ?: context.getString(R.string.keymap_paused)
        KeyBinding.Off -> ""
    }
}
