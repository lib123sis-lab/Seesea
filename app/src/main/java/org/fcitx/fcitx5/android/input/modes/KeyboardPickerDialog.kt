/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.dialog.KeyboardChoiceDialog
import org.fcitx.fcitx5.android.utils.localizedResources

/** Presentation only. Session ownership is checked by the caller on selection. */
internal class KeyboardPickerDialog(
    private val context: Context,
    private val service: FcitxInputMethodService,
) {
    fun show(
        checkedId: String,
        onSelect: (SeeseaKeyboard) -> Unit,
        onDismiss: () -> Unit,
    ) {
        val pickerPrefs = service.getSharedPreferences(KeyboardPickerPanel.PREFS, Context.MODE_PRIVATE)
        val items = KeyboardPickerPanel.ordered(pickerPrefs)
        if (items.isEmpty()) return
        val strings = context.localizedResources()
        val choices = items.map { keyboard ->
            val checked = keyboard.id == checkedId
            KeyboardChoiceDialog.Choice(
                title = strings.getString(keyboard.titleRes()),
                checked = checked,
                glyph = keyboard.glyph(),
                summary = keyboard.summary(strings)
            ) {
                if (!checked) onSelect(keyboard)
            }
        }
        KeyboardChoiceDialog.show(context, strings.getString(R.string.i18n_m2_mode_picker_title), choices) {
            service.showDialog(it, onDismiss = onDismiss)
        }
    }

    private fun SeeseaKeyboard.titleRes(): Int = when (this) {
        SeeseaKeyboard.PINYIN_26 -> R.string.settings_language_mode_pinyin_26
        SeeseaKeyboard.PINYIN_9 -> R.string.settings_language_mode_pinyin_9
        SeeseaKeyboard.HANDWRITING -> R.string.settings_language_mode_handwriting
        SeeseaKeyboard.ENGLISH -> R.string.settings_language_mode_english
        SeeseaKeyboard.WUBI -> labelRes
        SeeseaKeyboard.STROKE -> labelRes
        SeeseaKeyboard.JAPANESE -> labelRes
        SeeseaKeyboard.KOREAN -> labelRes
        SeeseaKeyboard.FRENCH -> labelRes
        SeeseaKeyboard.GERMAN -> labelRes
        SeeseaKeyboard.RUSSIAN -> labelRes
        SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT -> labelRes
    }

    private fun SeeseaKeyboard.glyph(): String = when (this) {
        SeeseaKeyboard.PINYIN_26 -> "拼"
        SeeseaKeyboard.PINYIN_9 -> "拼"
        SeeseaKeyboard.HANDWRITING -> "写"
        SeeseaKeyboard.ENGLISH -> "A"
        SeeseaKeyboard.WUBI -> "五"
        SeeseaKeyboard.STROKE -> "一"
        SeeseaKeyboard.JAPANESE -> "あ"
        SeeseaKeyboard.KOREAN -> "한"
        SeeseaKeyboard.FRENCH -> "Fr"
        SeeseaKeyboard.GERMAN -> "De"
        SeeseaKeyboard.RUSSIAN -> "Я"
        SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT -> "双"
    }

    private fun SeeseaKeyboard.summary(strings: android.content.res.Resources): String = when (this) {
        SeeseaKeyboard.PINYIN_26 -> strings.getString(R.string.settings_language_mode_desc_pinyin_26)
        SeeseaKeyboard.PINYIN_9 -> strings.getString(R.string.settings_language_mode_desc_pinyin_9)
        SeeseaKeyboard.HANDWRITING -> strings.getString(
            if (InputToolPreferences.enabled(service, InputToolPreferences.Tool.HANDWRITING))
                R.string.settings_language_mode_handwriting_on
            else R.string.settings_language_mode_handwriting_off
        )
        // P1 的 Alphabet 行写 QWERTY；M-15 只要求显示名是「英语」，底层 ID 不动。
        SeeseaKeyboard.ENGLISH -> "QWERTY"
        SeeseaKeyboard.WUBI -> strings.getString(R.string.layout_wubi_summary)
        SeeseaKeyboard.STROKE -> strings.getString(R.string.layout_stroke_summary)
        SeeseaKeyboard.JAPANESE -> strings.getString(R.string.layout_ja_summary)
        SeeseaKeyboard.KOREAN -> strings.getString(R.string.layout_ko_summary)
        SeeseaKeyboard.FRENCH -> "AZERTY"
        SeeseaKeyboard.GERMAN -> "QWERTZ"
        SeeseaKeyboard.RUSSIAN -> "ЙЦУКЕН"
        SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT -> strings.getString(R.string.sp_summary)
    }
}
