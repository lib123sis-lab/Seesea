// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import androidx.lifecycle.ViewModel
import org.fcitx.fcitx5.android.data.keycustom.BarBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.data.keycustom.KeyDefaults
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout

internal typealias KeyRules = Map<KeySlot, KeyBinding>

/** Only simulate actions that stay inside this editor. New tools open their binding by default. */
internal enum class PreviewTool {
    CONFIGURE, MODE, PAIR, CHARACTER, INK, SCRIPT, MORE, SELECT_ALL, UNDO, CLEAR, NEWLINE, EDIT_HINT;

    companion object {
        fun resolve(binding: String): PreviewTool {
            if (binding.startsWith(KeyCommands.MODE_PREFIX)) return MODE
            return when (KeyCommands.target(binding).removePrefix("lift:")) {
                "layout" -> PAIR
                "penguin" -> CHARACTER
                ToolbarLayout.INK_ID -> INK
                KeyCommands.SCRIPT, "script" -> SCRIPT
                ToolbarLayout.MORE_ID -> MORE
                KeyCommands.SELECT_ALL -> SELECT_ALL
                KeyCommands.UNDO -> UNDO
                KeyCommands.CLEAR -> CLEAR
                KeyCommands.NEWLINE -> NEWLINE
                KeyCommands.SEND, KeyCommands.SEARCH, KeyCommands.DONE_NEXT -> EDIT_HINT
                else -> CONFIGURE
            }
        }
    }
}

internal enum class KeyActionGroup {
    TOOLS, EDIT, KEYBOARD, TEXT;

    companion object {
        fun keyboardColumns(count: Int, max: Int): Int =
            if (count == 4) 2 else minOf(max, count.coerceAtLeast(1))

        fun forTool(id: String) = when {
            id.startsWith("edit:") -> EDIT
            id.startsWith("keyboard:") || id == "layout" || id == ToolbarLayout.INK_ID ||
                id.removePrefix("lift:") == ToolbarLayout.COMPACT_ID -> KEYBOARD
            else -> TOOLS
        }
    }
}

/** Keep preview navigation local. A single undo snapshot lasts only as long as its message. */
internal class KeyEditSession : ViewModel() {
    private var letters = ""
    private var lastChinese = ""
    var previewInkOnKeys = false
        private set
    private var inkInitialized = false

    fun initializeInk(onKeys: Boolean) {
        if (!inkInitialized) {
            previewInkOnKeys = onKeys
            inkInitialized = true
        }
    }

    fun currentChineseLayout(enabled: List<String>) =
        lastChinese.takeIf { it in enabled } ?: enabled.firstOrNull { it in BarBindings.typing }

    fun previewPair(source: KeySlot, pair: List<String>): Boolean {
        val current = BarBindings.surface(layout, previewInkOnKeys)
        val target = BarBindings.next(pair, current)
        val onKeys = target == BarBindings.INK_KEYS
        val display = if (onKeys) lastChinese.takeIf { it in BarBindings.typing && it !in listOf("wubi", "stroke") }
            ?: "pinyin_26" else target
        if (!previewMode(source, display, BarBindings.chinese)) return false
        previewInkOnKeys = onKeys
        return true
    }

    fun togglePreviewInk(source: KeySlot, enabled: List<String>): Boolean {
        if ("handwriting" !in enabled) return false
        val onKeys = KeyCommands.nextInkOnKeys(layout == "handwriting", previewInkOnKeys)
        val target = if (onKeys) currentChineseLayout(enabled) ?: return false else "handwriting"
        if (!previewMode(source, target, enabled)) return false
        previewInkOnKeys = onKeys
        return true
    }

    var layout = ""
        set(value) {
            if (field != value) {
                symbolsPage = 0
                previewCaps = false
                previewCapsLocked = false
                previewExpanded = false
                previewCandidatePage = 0
            }
            field = value
            if (value in BarBindings.typing) lastChinese = value
            if (value !in setOf("numbers", "symbols", "bar")) letters = value
        }
    var symbolsPage = 0
    var slot = KeySlot(KeyRef("", "space"), KeyGesture.UP)
    var toolbar = false
    var editing = false
    var navigationTap = false
    var actionGroup = KeyActionGroup.TOOLS
    var previewCaps = false
        private set
    var previewCapsLocked = false
        private set
    var previewExpanded = false
    var previewCandidatePage = 0
    var previewTraditional = false

    fun previewCandidates(source: KeySlot): Boolean {
        val key = source.key
        val gesture = source.gesture
        when {
            key == KeyRef("bar", "words") && (gesture == KeyGesture.LEFT || gesture == KeyGesture.RIGHT) ->
                previewCandidatePage = 1 - previewCandidatePage
            (key == KeyRef("bar", "expand") || key == KeyRef("pinyin_9", "n1")) && gesture == KeyGesture.TAP ->
                previewExpanded = !previewExpanded
            else -> return false
        }
        closeSelection()
        slot = source
        navigationTap = true
        return true
    }

    fun nextMode(enabled: List<String>, current: String = layout): String? =
        if (enabled.isEmpty()) null else enabled[(enabled.indexOf(current) + 1) % enabled.size]

    fun previewMode(source: KeySlot, target: String, enabled: List<String>): Boolean {
        if (target !in enabled) return false
        previewInkOnKeys = false
        layout = target
        toolbar = false
        slot = source
        closeSelection()
        navigationTap = true
        return true
    }

    fun openSelection() {
        editing = true
        navigationTap = false
        actionGroup = when (val binding = rules[slot]) {
            is KeyBinding.Text, is KeyBinding.Symbols -> KeyActionGroup.TEXT
            is KeyBinding.Tool -> KeyActionGroup.forTool(binding.id)
            else -> KeyActionGroup.TOOLS
        }
    }

    private fun returnToLetters(enabled: List<String>) = letters.takeIf { it in enabled }
        ?: enabled.firstOrNull() ?: layout

    /** Simulate navigation locally. Keep the source key available for editing its tap. */
    fun navigatePreview(item: KeySlot, enabled: List<String>): Boolean {
        val key = item.key
        if (previewCandidates(item)) return true
        if (key.layout == layout && key.id == "caps" && layout != "stroke" &&
            (item.gesture == KeyGesture.TAP || item.gesture == KeyGesture.DOUBLE || item.gesture == KeyGesture.HOLD)) {
            if (item.gesture == KeyGesture.TAP) {
                previewCaps = !previewCaps
                previewCapsLocked = false
            } else {
                previewCapsLocked = !previewCapsLocked
                previewCaps = previewCapsLocked
            }
        } else if (key.layout == "bar" && key.id == "dots" && item.gesture == KeyGesture.HOLD) {
            return previewMode(item, "handwriting", enabled)
        } else if (item.gesture != KeyGesture.TAP) {
            return false
        } else if (key.layout == "bar" && key.id == "dots") {
            toolbar = !toolbar
        } else {
            if (key.layout != layout) return false
            layout = when (key.id) {
                "world" -> nextMode(enabled)?.also { previewInkOnKeys = false } ?: return false
                "numbers" -> "numbers"
                "symbols" -> "symbols"
                "abc" -> returnToLetters(enabled)
                else -> return false
            }
            toolbar = false
        }
        slot = item
        closeSelection()
        navigationTap = true
        return true
    }

    fun closeSelection() {
        editing = false
        navigationTap = false
    }

    fun back(enabled: List<String>): Boolean {
        when {
            editing -> closeSelection()
            previewExpanded -> { previewExpanded = false; closeSelection() }
            toolbar -> { toolbar = false; closeSelection() }
            layout == "numbers" || layout == "symbols" -> {
                layout = returnToLetters(enabled)
                closeSelection()
            }
            else -> return false
        }
        return true
    }

    var rules: KeyRules = emptyMap()
        private set
    private var previous: KeyRules? = null
    val canUndo get() = previous != null

    /** Show actual bindings, including arbitrary tap counts, once each. Ordinary taps need no guide. */
    fun notes(visible: Set<KeyRef>, handwriting: Boolean): Set<KeySlot> = buildSet {
        if (navigationTap) add(slot)
        if (slot in rules && slot.key in visible) add(slot)
        for (saved in rules.keys) if (saved.key in visible) add(saved)
        fun note(area: String, id: String, action: KeyGesture) {
            val key = KeyRef(area, id)
            if (key in visible) add(KeySlot(key, action))
        }
        note(layout, "space", KeyGesture.UP)
        if (handwriting) note("bar", "dots", KeyGesture.HOLD)
        note(layout, "world", KeyGesture.HOLD)
        if (layout == "handwriting") note(layout, "back", KeyGesture.LEFT)
        else if (KeyDefaults.canSlideToClear(KeyRef(layout, "back"))) note(layout, "back", KeyGesture.STAY)
        if (toolbar) note("bar", "t-layout", KeyGesture.HOLD)
        // An explicit deletion shadows the inherited action, even after reopening the editor.
        removeAll { rules[it] == KeyBinding.Off }
    }

    // Delete an assignment entirely, except when an inherited action needs an explicit override.
    fun withoutAction(hasDefault: Boolean): KeyRules =
        if (hasDefault) rules + (slot to KeyBinding.Off) else rules - slot

    fun forgetUndo() { previous = null }

    fun refresh(current: KeyRules) {
        if (rules != current) forgetUndo()
        rules = current
    }

    fun save(next: KeyRules, persist: (KeyRules) -> Boolean): Boolean {
        if (next == rules) return true
        if (!persist(next)) return false
        previous = rules
        rules = next
        return true
    }

    fun undo(persist: (KeyRules) -> Boolean): Boolean {
        val last = previous ?: return false
        if (!persist(last)) return false
        rules = last
        forgetUndo()
        return true
    }
}
