// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import android.app.Dialog
import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard.Mode
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard.Side
import org.fcitx.fcitx5.android.input.dialog.KeyboardChoiceDialog
import org.fcitx.fcitx5.android.utils.localizedResources

internal object CompactKeyboardDialog {
    fun show(
        context: Context, selected: Mode, showDialog: (Dialog) -> Unit,
        select: (Mode) -> Unit = CompactKeyboard::select
    ) {
        val strings = context.localizedResources()
        val position = when (CompactKeyboard.side()) {
            Side.LEFT -> R.string.compact_left
            Side.CENTER -> R.string.compact_center
            Side.RIGHT -> R.string.compact_right
        }
        val choices = Mode.entries.map { mode ->
            val (label, icon) = when (mode) {
                Mode.FULL -> R.string.compact_full to R.drawable.ic_baseline_keyboard_24
                Mode.ONE_HAND -> R.string.compact_one_hand to R.drawable.ic_compact_one_hand
                Mode.HANDED -> R.string.compact_split to R.drawable.ic_compact_split
                Mode.FLOATING -> R.string.compact_floating to R.drawable.ic_toolbar_compact_keyboard
            }
            KeyboardChoiceDialog.Choice(
                title = strings.getString(label),
                checked = mode == selected,
                summary = if (mode == Mode.ONE_HAND) strings.getString(position) else null,
                icon = icon
            ) {
                // Keep the saved one-hand position. An explicit tap can override automatic floating.
                select(mode)
            }
        }
        KeyboardChoiceDialog.show(context, strings.getString(R.string.compact_keyboard), choices, showDialog)
    }
}
