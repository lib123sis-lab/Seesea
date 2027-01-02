/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.data.keyboard.KeyboardPickerPanel
import org.fcitx.fcitx5.android.data.keyboard.SeeseaKeyboard
import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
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
                glyph = keyboard.glyph()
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
}
