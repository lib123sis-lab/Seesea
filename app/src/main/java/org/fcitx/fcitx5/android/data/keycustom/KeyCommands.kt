// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import android.content.Context
import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keyboard.KeyModeCommands

/** Stable binding IDs. Built-in commands do not depend on which toolbar buttons are visible. */
internal object KeyCommands {
    const val PASTE = "edit:paste"
    const val SELECT_ALL = "edit:select-all"
    const val UNDO = "edit:undo"
    const val CLEAR = "edit:clear"
    const val NEWLINE = "edit:newline"
    const val SEND = "edit:send"
    const val SEARCH = "edit:search"
    const val DONE_NEXT = "edit:done-next"
    const val MODE_PREFIX = "keyboard:mode:"
    const val SCRIPT = "keyboard:script"
    const val SETTINGS = "tool:settings"

    /** The bottom shortcut opens the gallery. A regular character key plays a reaction. */
    fun target(id: String): String = when (id) {
        "lift:penguin" -> "theme"
        "lift:script" -> SCRIPT
        else -> id
    }

    fun nextInkOnKeys(padVisible: Boolean, currentlyOnKeys: Boolean) = padVisible || !currentlyOnKeys

    /** A destination shows where it goes, even when its label is longer than the key. */
    fun shortLabel(id: String): String? {
        if (!id.startsWith(MODE_PREFIX)) return null
        return when (id.removePrefix(MODE_PREFIX)) {
            "pinyin_26" -> "26"
            "pinyin_9" -> "9"
            "handwriting" -> "手"
            "english" -> "EN"
            "wubi" -> "五"
            "stroke" -> "画"
            "sp_xiaohe" -> "鹤"
            "sp_ziranma" -> "自"
            "sp_ms" -> "微"
            "ja" -> "あ"
            "ko" -> "한"
            "fr" -> "FR"
            "de" -> "DE"
            "ru" -> "РУ"
            else -> null
        }
    }

    private val fixed = linkedMapOf(
        PASTE to R.string.keymap_action_paste,
        SELECT_ALL to R.string.keymap_action_select_all,
        UNDO to R.string.keymap_action_undo,
        CLEAR to R.string.keymap_action_clear,
        NEWLINE to R.string.keymap_action_newline,
        SEND to R.string.keymap_action_send,
        SEARCH to R.string.keymap_action_search,
        DONE_NEXT to R.string.keymap_action_done_next,
        SCRIPT to R.string.keymap_action_script,
        SETTINGS to R.string.keymap_action_settings
    )

    fun isEdit(id: String) = id.startsWith("edit:") && id in fixed

    // An explicit shortcut is independent of the temporary return icon shown during composition.
    fun editorAction(id: String, options: Int): Int? = when (id) {
        SEND -> EditorInfo.IME_ACTION_SEND
        SEARCH -> EditorInfo.IME_ACTION_SEARCH
        DONE_NEXT -> if ((options and EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_NEXT)
            EditorInfo.IME_ACTION_NEXT else EditorInfo.IME_ACTION_DONE
        else -> null
    }

    // A disabled mode can be restored from a backup, but must never switch or eat a keypress.
    fun valid(id: String): Boolean = id in fixed ||
        id.startsWith(MODE_PREFIX) && KeyModeCommands.valid(id.removePrefix(MODE_PREFIX))

    fun available(context: Context, id: String): Boolean = id in fixed ||
        id.startsWith(MODE_PREFIX) && id.removePrefix(MODE_PREFIX) in KeyModeCommands.enabled(context)

    fun labels(context: Context): Map<String, String> = buildMap {
        fixed.forEach { (id, res) -> put(id, context.getString(res)) }
        KeyModeCommands.enabled(context).forEach { (id, label) -> put(MODE_PREFIX + id, label) }
    }

    fun label(context: Context, id: String): String? {
        fixed[id]?.let { return context.getString(it) }
        if (!id.startsWith(MODE_PREFIX)) return null
        return KeyModeCommands.label(context, id.removePrefix(MODE_PREFIX))
    }
}
