// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.data.keycustom.BindingCodec
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** Local trial editor. Caret offsets are UTF-16 indices, while movement and deletion use graphemes. */
internal class KeyPreviewText {
    private data class State(val text: String = "", val caret: Int = text.length, val selected: Boolean = false)

    private var state = State()
    private var beforeInsert: State? = null
    val text get() = state.text
    val selected get() = state.selected
    val caret get() = state.caret

    fun insert(value: String): Boolean {
        val retained = if (selected) 0 else text.length
        if (value.isEmpty() || value.length > LIMIT - retained) return false
        beforeInsert = state
        state = if (selected) State(value) else edited(text.replaceRange(caret, caret, value), caret + value.length)
        return true
    }

    fun selectAll(): Boolean {
        if (text.isEmpty() || selected) return false
        state = State(text, selected = true)
        return true
    }

    fun undo(): Boolean {
        state = beforeInsert ?: return false
        beforeInsert = null
        return true
    }

    fun clear(): Boolean {
        if (text.isEmpty()) return false
        state = State()
        beforeInsert = null
        return true
    }

    fun backspace(): Boolean {
        if (selected) return clear()
        if (caret == 0) return false
        val start = offset(-1)
        state = edited(text.removeRange(start, caret), start)
        beforeInsert = null
        return true
    }

    fun move(delta: Int): Boolean {
        if (delta == 0) return false
        val next = when {
            !selected -> offset(delta)
            delta < 0 -> 0
            else -> text.length
        }
        if (next == caret && !selected) return false
        state = State(text, next)
        return true
    }

    private fun offset(delta: Int): Int {
        val stops = IntArray(text.length + 1)
        val matcher = clusters.matcher(text)
        var last = 0
        var current = 0
        while (matcher.find()) {
            stops[++last] = matcher.end()
            if (matcher.end() <= caret) current = last
        }
        return stops[current + delta.coerceIn(-current, last - current)]
    }

    // An edit can join the adjacent glyphs, e.g. inserting a ZWJ between two emoji.
    private fun edited(value: String, index: Int): State {
        if (index == 0 || index == value.length) return State(value, index)
        val matcher = clusters.matcher(value)
        while (matcher.find()) if (matcher.end() >= index) return State(value, matcher.end())
        return State(value)
    }

    private companion object {
        // Allow any saved phrase to be tried whole while still bounding repeated pastes.
        const val LIMIT = BindingCodec.MAX_LENGTH
        val clusters: Pattern = try {
            Pattern.compile("\\X")
        } catch (_: PatternSyntaxException) {
            // On older runtimes still move by whole code points, including line breaks.
            Pattern.compile(".", Pattern.DOTALL)
        }
    }
}
