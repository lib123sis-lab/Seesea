// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode

internal object DirectAlphabet {
    fun name(language: KeyboardMode, context: android.content.Context) = when (language) {
        KeyboardMode.Wubi -> context.getString(org.fcitx.fcitx5.android.R.string.layout_wubi)
        KeyboardMode.Stroke -> context.getString(org.fcitx.fcitx5.android.R.string.layout_stroke)
        KeyboardMode.Japanese -> "日本語"
        KeyboardMode.Korean -> "한국어"
        KeyboardMode.French -> "Français"
        KeyboardMode.German -> "Deutsch"
        KeyboardMode.Russian -> "Русский"
        else -> error("Not a direct keyboard")
    }

    fun keys(language: KeyboardMode): Pair<List<String>, Map<Char, Char>> {
        val rows = when (language) {
            KeyboardMode.Japanese, KeyboardMode.Wubi -> listOf("QWERTYUIOP","ASDFGHJKL","ZXCVBNM")
            KeyboardMode.Korean -> listOf("ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ","ㅁㄴㅇㄹㅎㅗㅓㅏㅣ","ㅋㅌㅊㅍㅠㅜㅡ")
            KeyboardMode.French -> listOf("AZERTYUIOP", "QSDFGHJKLM", "WXCVBN")
            KeyboardMode.German -> listOf("QWERTZUIOPÜ", "ASDFGHJKLÖÄ", "YXCVBNM")
            KeyboardMode.Russian -> listOf("ЙЦУКЕНГШЩЗХЪ", "ФЫВАПРОЛДЖЭ", "ЯЧСМИТЬБЮ")
            else -> error("Not a direct keyboard")
        }
        val alt = rows.joinToString("").zip("1234567890@*+-=/()#%&'!?~:.,<>[]_").toMap().toMutableMap()
        when (language) {
            KeyboardMode.French -> alt.putAll(mapOf(
                'A' to 'à','Z' to 'â','E' to 'é','R' to 'è','T' to 'ê','Y' to 'ë',
                'U' to 'ù','I' to 'î','O' to 'ô','P' to 'œ','Q' to 'æ','S' to 'ï',
                'D' to 'û','F' to 'ü','C' to 'ç','M' to '’'))
            KeyboardMode.Korean -> alt.putAll("ㅂㅈㄷㄱㅅㅐㅔ".zip("ㅃㅉㄸㄲㅆㅒㅖ"))
            KeyboardMode.German -> alt['S'] = 'ß'
            KeyboardMode.Russian -> alt['Е'] = 'ё'
            else -> Unit
        }
        return rows to alt
    }
}
