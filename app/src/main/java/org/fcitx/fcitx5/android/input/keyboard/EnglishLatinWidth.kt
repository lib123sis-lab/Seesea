/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.FormattedText

/**
 * The English keyboard emits ordinary ASCII Latin letters, digits, punctuation and spaces,
 * even if a Fcitx fullwidth module was left active. The conversion is limited to this
 * input method's native output, not arbitrary pasted/user-selected text.
 *
 * Each fullwidth ASCII character and U+3000 maps to one UTF-16 code unit:
 * cursor positions and Fcitx composing ranges remain unchanged. In particular,
 * existing U+0020 spaces are NEVER inserted, removed or collapsed. Chinese
 * characters, emoji, other languages and candidate boundaries are untouched.
 */
internal object EnglishLatinWidth {
    private fun convert(character: Char): Char = when (character) {
        '\u3000' -> ' '
        in '\uFF01'..'\uFF5E' -> (character.code - 0xFEE0).toChar()
        else -> character
    }

    fun normalize(text: String): String {
        if (text.none { it == '\u3000' || it in '\uFF01'..'\uFF5E' }) return text
        return buildString(text.length) { for (character in text) append(convert(character)) }
    }

    fun normalize(text: FormattedText): FormattedText {
        val parts = text.strings.map(::normalize).toTypedArray()
        if (text.strings.indices.all { parts[it] == text.strings[it] }) return text
        return FormattedText(parts, text.flags, text.cursor)
    }
}
