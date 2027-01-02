/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin

internal object PinyinDigits {
    private fun digitOf(c: Char): Char? = when (c) {
        in 'a'..'c' -> '2'
        in 'd'..'f' -> '3'
        in 'g'..'i' -> '4'
        in 'j'..'l' -> '5'
        in 'm'..'o' -> '6'
        in 'p'..'s' -> '7'
        in 't'..'v' -> '8'
        in 'w'..'z' -> '9'
        else -> null
    }

    fun encodeDigits(text: String): String = buildString {
        for (raw in text) {
            val c = raw.lowercaseChar()
            if (c in '2'..'9') {
                append(c)
                continue
            }
            val digit = digitOf(c) ?: continue
            append(digit)
        }
    }
}
