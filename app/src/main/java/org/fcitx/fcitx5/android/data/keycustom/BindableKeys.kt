// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import org.fcitx.fcitx5.android.data.keyboard.DirectAlphabet
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.data.picker.PickerData

/** Stable IDs for restoring key modes without constructing keyboard views or popup actions.
 * HandleModeTest checks the complete set against the actual layouts used by the editor. */
internal object BindableKeys {
    val symbols by lazy {
        PickerData.Symbol.flatMap { it.second.toList() }.filter { it.isNotEmpty() }.distinct()
    }
    val symbolBottom = listOf("abc", "comma", "numbers", "face", "space", "dot", "back", "enter")

    val pad = listOf("world", "center", "back")
    val strip = listOf("dots", "words", "expand")
    val lift = listOf("liftL", "liftR")

    /** All bindable keys including layouts, number rows and tools currently hidden in settings.
     *  The two handles keep their original, independent preference names. */
    fun withControls(keys: Set<KeyRef>): Set<KeyRef> = buildSet {
        addAll(keys)
        add(KeyRef("pinyin_9", "side"))
        pad.forEach { add(KeyRef("handwriting", it)) }
        (strip + lift).forEach { add(KeyRef("bar", it)) }
        (ToolbarLayout.TOOLS + ToolbarLayout.MORE_ID).forEach { add(KeyRef("bar", "t-$it")) }
        (symbols + symbolBottom).forEach { add(KeyRef("symbols", it)) }
    }

    val all: Set<KeyRef> by lazy {
        withControls(buildSet {
            fun addKeys(layout: String, ids: Iterable<String>) = ids.forEach { add(KeyRef(layout, it)) }
            val bottom = listOf("numbers", "comma", "world", "space", "dot", "enter", "back")
            val digits = (0..9).map { "num$it" }
            for (layout in KeyLayout.entries) {
                val id = layout.modeId ?: continue
                addKeys(id, bottom)
                if (layout == KeyLayout.NINE) {
                    addKeys(id, (1..9).map { "n$it" })
                    add(KeyRef(id, "face"))
                    continue
                }
                addKeys(id, digits)
                if (layout == KeyLayout.STROKE) {
                    addKeys(id, listOf("一", "丨", "丿", "丶", "乛"))
                    continue
                }
                add(KeyRef(id, "caps"))
                val mode = requireNotNull(KeyboardMode.of(id))
                val letters = if (mode.direct) DirectAlphabet.keys(mode).first.joinToString("") else "abcdefghijklmnopqrstuvwxyz"
                addKeys(id, letters.map { it.lowercase() })
            }
            addKeys("numbers", (0..9).map(Int::toString))
            addKeys("numbers", listOf("+", "-", "/", "%", "=", "space", "back", "abc", "comma", "symbols", "dot", "enter"))
        })
    }
}
