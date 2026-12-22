// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import android.content.Context

internal object BarBindings {
    val chinese = listOf("pinyin_26", "pinyin_9", "wubi", "stroke", "sp_xiaohe", "sp_ziranma", "sp_ms")
    val buttons = listOf("more", "layout", "clipboard", "translation", "link", "voice", "calculator", "ink-mode", "settings", "penguin", "expand", "return")
    const val PAIR = "layout_pair"
    fun key(id: String) = "hold_$id"
    val keys = buttons.map(::key).toSet() + PAIR
    fun default(id: String) = when (id) {
        "more" -> "handwriting"
        "layout" -> "pair"
        "ink-mode" -> "typing"
        "penguin" -> "character"
        else -> "none"
    }
    fun validPair(ids: List<String>) = ids.size == 2 && ids[0] != ids[1] && ids.all { it in chinese }
    fun pair(raw: String?) = raw.orEmpty().split(',').takeIf(::validPair) ?: chinese.take(2)
    fun next(ids: List<String>, current: String) = if (current == ids[0]) ids[1] else ids[0]
    fun valid(key: String, raw: String) = when (key) {
        PAIR -> validPair(raw.split(','))
        in keys -> raw == "none" || raw == "default" || KeyCustomSpecs.ACTIONS.any { it.first == raw }
        else -> false
    }

    // Legacy hold_* preferences remain readable by the backup codec only.
    fun write(context: Context, key: String, value: String) {
        require(valid(key, value))
        KeyCustomStore.preferences(context).edit().putString(key, value).apply()
    }
}
