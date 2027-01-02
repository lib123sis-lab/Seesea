/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin

import org.fcitx.fcitx5.android.data.pinyin.PinyinLetters

internal object PinyinLetters {
    fun normalize(text: String): String {
        if (text.all { it in 'a'..'z' }) return text
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return buildString(decomposed.length) {
            for (raw in decomposed) {
                if (Character.getType(raw) == Character.NON_SPACING_MARK.toInt()) continue
                val ch = raw.lowercaseChar()
                if (ch in 'a'..'z') append(ch)
            }
        }
    }
}
