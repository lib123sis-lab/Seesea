/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.popup

/**
 * based on
 * [fcitx5/src/im/keyboard/longpress.cpp](https://github.com/fcitx/fcitx5/blob/5.0.18/src/im/keyboard/longpress.cpp#L15)
 */
val PopupPreset: Map<String, Array<String>> = hashMapOf(
    //
    // Latin
    //
    "q" to arrayOf("1", "Q"),
    "w" to arrayOf("2", "W"),
    "e" to arrayOf("3", "E", "ē", "é", "ě", "è"),
    "r" to arrayOf("4", "R"),
    "t" to arrayOf("5", "T"),
    "y" to arrayOf("6", "Y"),
    "u" to arrayOf("7", "U", "ū", "ú", "ǔ", "ù"),
    "i" to arrayOf("8", "I", "ī", "í", "ǐ", "ì"),
    "o" to arrayOf("9", "O", "ō", "ó", "ǒ", "ò"),
    "p" to arrayOf("0", "P"),
    "a" to arrayOf("@", "A", "ā", "á", "ǎ", "à"),
    "s" to arrayOf("*", "S"),
    "d" to arrayOf("+", "D"),
    "f" to arrayOf("—", "-", "￫", "F"),
    "g" to arrayOf("=", "G"),
    "h" to arrayOf("/", "H"),
    "j" to arrayOf("#", "J"),
    "k" to arrayOf("(", "《", "{", "K"),
    "l" to arrayOf(")", "》", "}", "L"),
    "z" to arrayOf("`", "‘", "’", "‘’", "ż", "ž", "ź", "Z"),
    "x" to arrayOf("×", ":", ";", "X"),
    "c" to arrayOf("C", "“", "”", "“”"),
    "v" to arrayOf("?", "V"),
    "b" to arrayOf("!", "B", "¡"),
    "n" to arrayOf("~", "N"),
    "m" to arrayOf("…", "、", "M"),
    // Nine-key letter groups (long-press shows every letter of the key)
    "abc" to arrayOf("a", "b", "c"),
    "def" to arrayOf("d", "e", "f"),
    "ghi" to arrayOf("g", "h", "i"),
    "jkl" to arrayOf("j", "k", "l"),
    "mno" to arrayOf("m", "n", "o"),
    "pqrs" to arrayOf("p", "q", "r", "s"),
    "tuv" to arrayOf("t", "u", "v"),
    "wxyz" to arrayOf("w", "x", "y", "z"),
    //
    // Upper case Latin
    //
    "Q" to arrayOf("1", "q"),
    "W" to arrayOf("2", "w"),
    "E" to arrayOf("3", "e", "Ē", "É", "Ě", "È"),
    "R" to arrayOf("4", "r"),
    "T" to arrayOf("5", "t"),
    "Y" to arrayOf("6", "y"),
    "U" to arrayOf("7", "u", "Ū", "Ú", "Ǔ", "Ù"),
    "I" to arrayOf("8", "i", "Ī", "Í", "Ǐ", "Ì"),
    "O" to arrayOf("9", "o", "Ō", "Ó", "Ǒ", "Ò"),
    "P" to arrayOf("0", "p"),
    "A" to arrayOf("@", "a", "Ā", "Á", "Ǎ", "À"),
    "S" to arrayOf("*", "s"),
    "D" to arrayOf("+", "d"),
    "F" to arrayOf("-", "f", "——"),
    "G" to arrayOf("=", "g"),
    "H" to arrayOf("/", "h"),
    "J" to arrayOf("#", "j"),
    "K" to arrayOf("(", "《", "{", "k"),
    "L" to arrayOf(")", "》", "}", "l", "Ł"),
    "Z" to arrayOf("`", "‘", "’", "‘’", "ż", "ž", "ź", "Z"),
    "X" to arrayOf("×", ":", ";", "X"),
    "C" to arrayOf("C", "“", "”", "“”"),
    "V" to arrayOf("?", "v"),
    "B" to arrayOf("!", "b", "¡"),
    "N" to arrayOf("~", "n", "Ñ", "Ń"),
    "M" to arrayOf("…", "、", "m"),
    //
    // Upper case Cyrillic
    //
    "г" to arrayOf("ғ"),
    "е" to arrayOf("ё"),      // this in fact NOT the same E as before
    "и" to arrayOf("ӣ", "і"), // і is not i
    "й" to arrayOf("ј"),      // ј is not j
    "к" to arrayOf("қ", "ҝ"),
    "н" to arrayOf("ң", "һ"), // һ is not h
    "о" to arrayOf("ә", "ө"),
    "ч" to arrayOf("ҷ", "ҹ"),
    "ь" to arrayOf("ъ"),
    //
    // Cyrillic
    //
    "Г" to arrayOf("Ғ"),
    "Е" to arrayOf("Ё"),      // This In Fact Not The Same E As Before
    "И" to arrayOf("Ӣ", "І"), // І is sot I
    "Й" to arrayOf("Ј"),      // Ј is sot J
    "К" to arrayOf("Қ", "Ҝ"),
    "Н" to arrayOf("Ң", "Һ"), // Һ is not H
    "О" to arrayOf("Ә", "Ө"),
    "Ч" to arrayOf("Ҷ", "Ҹ"),
    "Ь" to arrayOf("Ъ"),
    //
    // Arabic
    //
    // This renders weirdly in text editors, but is valid code.
    "ا" to arrayOf("أ", "إ", "آ", "ء"),
    "ب" to arrayOf("پ"),
    "ج" to arrayOf("چ"),
    "ز" to arrayOf("ژ"),
    "ف" to arrayOf("ڤ"),
    "ك" to arrayOf("گ"),
    "ل" to arrayOf("لا"),
    "ه" to arrayOf("ه"),
    "و" to arrayOf("ؤ"),
    //
    // Hebrew
    //
    // Likewise, this will render oddly, but is still valid code.
    "ג" to arrayOf("ג׳"),
    "ז" to arrayOf("ז׳"),
    "ח" to arrayOf("ח׳"),
    "צ׳" to arrayOf("צ׳"),
    "ת" to arrayOf("ת׳"),
    "י" to arrayOf("ײַ"),
    "י" to arrayOf("ײ"),
    "ח" to arrayOf("ױ"),
    "ו" to arrayOf("װ"),
    //
    // Numbers
    //
    "0" to arrayOf("∅", "ⁿ", "⁰"),
    "1" to arrayOf("¹", "½", "⅓", "¼", "⅕", "⅙", "⅐", "⅛", "⅑", "⅒"),
    "2" to arrayOf("²", "⅖", "⅔"),
    "3" to arrayOf("³", "⅗", "¾", "⅜"),
    "4" to arrayOf("⁴", "⅘", "⅝", "⅚"),
    "5" to arrayOf("⁵", "⅝", "⅚"),
    "6" to arrayOf("⁶"),
    "7" to arrayOf("⁷", "⅞"),
    "8" to arrayOf("⁸"),
    "9" to arrayOf("⁹"),
    //
    // Punctuation
    //
    "." to arrayOf(",", "?", "!", ":", ";", "_", "%", "$", "^", "&"),
    "-" to arrayOf("—", "–", "·"),
    "?" to arrayOf("¿", "‽"),
    "'" to arrayOf("‘", "’", "‚", "›", "‹"),
    "!" to arrayOf("¡"),
    "\"" to arrayOf("“", "”", "„", "»", "«"),
    "/" to arrayOf("÷"),
    "#" to arrayOf("№"),
    "%" to arrayOf("‰", "℅"),
    "^" to arrayOf("↑", "↓", "←", "→"),
    "+" to arrayOf("±"),
    "<" to arrayOf("≤", "«", "‹", "⟨"),
    "=" to arrayOf("∞", "≠", "≈"),
    ">" to arrayOf("≥", "»", "›", "⟩"),
    "°" to arrayOf("′", "″", "‴"),
    //
    // Currency
    //
    "$" to arrayOf("¢", "€", "£", "¥", "₹", "₽", "₺", "₩", "₱", "₿"),
)

internal fun digitLetterPopup(keys: Array<String>): Boolean =
    keys.size in 4..5 && keys.first().singleOrNull()?.let { it in '2'..'9' } == true &&
        (1 until keys.size).all { keys[it].length == 1 && keys[it][0] in 'a'..'z' }

/** Leave the digit under the finger without reversing letters at the right edge. */
internal fun digitLetterOrder(size: Int, focus: Int): IntArray = IntArray(size) { column ->
    when {
        column == focus -> 0
        column < focus -> column + 1
        else -> column
    }
}

/** Fixed left-to-right menus use this focused column; other menus keep adaptive ordering. */
internal fun fixedPopupFocusColumn(keys: Array<String>): Int? = when {
    keys.contentEquals(arrayOf("0", "1")) -> 0
    keys.contentEquals(arrayOf("C", "“", "”", "“”")) -> 1
    keys.contentEquals(arrayOf("—", "-", "￫", "F")) -> 1
    // 用户指定顺序：× : ; X 一行四列，默认停在 ":"（X 键的备用字符）。
    keys.contentEquals(arrayOf("×", ":", ";", "X")) -> 1
    // 用户指定顺序：底行 ` ‘ ’ ‘’、顶行 ż ž ź Z；默认停在 ‘（更常用），Z 键仍保留在最后。
    keys.contentEquals(arrayOf("`", "‘", "’", "‘’", "ż", "ž", "ź", "Z")) -> 1
    // 长按 m/M：省略号在首位，默认仍停在「、」。
    keys.contentEquals(arrayOf("…", "\\", "M")) -> 1
    keys.contentEquals(arrayOf("…", "\\", "m")) -> 1
    // Nine-key letter groups: keep A→B→C… order instead of shuffling columns.
    keys.isNotEmpty() && keys.all { it.length == 1 && it[0] in 'a'..'z' } -> 0
    else -> null
}

internal fun popupUsesLiteralCommit(key: String): Boolean =
    key in setOf("—", "——", "￫", "《", "》", "“", "”", "“”", "‘’")
