// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

/** API 23 accepts UTF-16 lengths only. Inspect just the requested side of the caret. */
internal object LegacyCursorDeletion {
    fun units(text: CharSequence?, count: Int, before: Boolean): Int? {
        if (count == 0) return 0
        if (text == null || count < 0 || count > text.length) return null
        var consumed = 0
        repeat(count) {
            if (consumed >= text.length) return null
            val index = if (before) text.lastIndex - consumed else consumed
            val ch = text[index]
            if (ch.isSurrogate()) {
                val start = if (before) index - 1 else index
                if (start < 0 || start >= text.lastIndex ||
                    !Character.isSurrogatePair(text[start], text[start + 1])) return null
                consumed++
            }
            consumed++
        }
        return consumed
    }
}

