// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal object InputModeCycle {
    /** Labels are resources so the picker follows the app language, not the system one. */
    enum class Choice(@StringRes val labelRes: Int) {
        PINYIN_26(R.string.i18n_m2_mode_pinyin26),
        PINYIN_9(R.string.i18n_m2_mode_pinyin9),
        HANDWRITING(R.string.i18n_m2_mode_handwriting), ENGLISH(R.string.i18n_m2_mode_english)
    }
    fun choices(handwriting: Boolean, password: Boolean = false): List<Choice> =
        if (password) listOf(Choice.ENGLISH) else Choice.entries.filter { handwriting || it != Choice.HANDWRITING }
    fun next(current: Choice, handwriting: Boolean, password: Boolean = false): Choice {
        if (password) return Choice.ENGLISH
        val cycle = Choice.entries.filter { handwriting || it != Choice.HANDWRITING }
        if (current == Choice.HANDWRITING && !handwriting) return Choice.ENGLISH
        val index = cycle.indexOf(current)
        return cycle[(index + 1).mod(cycle.size)]
    }

    /**
     * Short press of the language key: stay inside the current Chinese layout's triad
     * (`layout → handwriting → English → layout`). [chinese] is the pinyin layout the user came
     * from, so returning from English restores 26-key or nine-key exactly as it was.
     */
    fun shortNext(
        current: Choice,
        chinese: Choice,
        handwriting: Boolean,
        password: Boolean = false,
    ): Choice {
        if (password) return Choice.ENGLISH
        val hand = if (handwriting) Choice.HANDWRITING else Choice.ENGLISH
        return when (current) {
            Choice.PINYIN_26, Choice.PINYIN_9 -> hand
            Choice.HANDWRITING -> Choice.ENGLISH
            Choice.ENGLISH -> if (chinese == Choice.PINYIN_9) Choice.PINYIN_9 else Choice.PINYIN_26
        }
    }

    /**
     * Long press of the language key: the only gesture that moves between the two Chinese
     * layouts (`26 → 9 → handwriting → 26`). English always returns to 26-key.
     */
    fun longNext(current: Choice, handwriting: Boolean, password: Boolean = false): Choice {
        if (password) return Choice.ENGLISH
        return when (current) {
            Choice.PINYIN_26 -> Choice.PINYIN_9
            Choice.PINYIN_9 -> if (handwriting) Choice.HANDWRITING else Choice.PINYIN_26
            Choice.HANDWRITING, Choice.ENGLISH -> Choice.PINYIN_26
        }
    }
}
