// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import android.content.Context
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode

internal object BarBindings {
    const val PAD = "handwriting"
    const val INK_KEYS = "ink-keys"
    val typing = (listOf(KeyboardMode.Pinyin26, KeyboardMode.Pinyin9) +
        KeyboardMode.doublePinyin + listOf(KeyboardMode.Wubi, KeyboardMode.Stroke)).map { it.id }
    val chinese = typing + listOf(INK_KEYS, PAD)
    fun surface(id: String, keyboardInk: Boolean) = when {
        id == PAD -> PAD
        keyboardInk && id in typing && id != "wubi" && id != "stroke" -> INK_KEYS
        else -> id
    }
    val buttons = listOf("more", "layout", "clipboard", "translation", "link", "voice", "calculator", "settings", "penguin", "expand", "return")
    const val PAIR = "layout_pair"
    fun default(id: String) = when (id) {
        "more" -> "handwriting"
        "layout" -> "pair"
        else -> "none"
    }
    fun validPair(ids: List<String>) = ids.size == 2 && ids[0] != ids[1] && ids.all { it in chinese }
    fun pair(raw: String?) = raw.orEmpty().split(',').takeIf(::validPair) ?: chinese.take(2)
    fun next(ids: List<String>, current: String) = if (current == ids[0]) ids[1] else ids[0]
    fun write(context: Context, key: String, value: String) {
        require(key == PAIR && validPair(value.split(',')))
        KeyCustomStore.preferences(context).edit().putString(key, value).apply()
    }
}
