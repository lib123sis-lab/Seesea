/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui.idle

import android.annotation.SuppressLint
import android.content.Context
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.BaseKeyboard
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.NumberRowSymbols

/**
 * G119: the `1`–`0` row. A short press keeps committing the digit; a long press opens a one-key
 * panel with the symbol the ?123 page pairs with that digit (`1`→`!`, `2`→`@`, …). The mapping
 * lives in [NumberRowSymbols] and is read from the symbol page itself, so both stay in sync.
 *
 * Only this row owns the symbol panels. Nine-key layouts and the ?123 page build their digits from
 * their own key definitions, so their behaviour is unchanged.
 */
@SuppressLint("ViewConstructor")
class NumberRow(ctx: Context, theme: Theme) : BaseKeyboard(ctx, theme, Layout) {
    companion object {
        val Layout = listOf(
            "1234567890".map { digit ->
                val symbol = NumberRowSymbols.symbolFor(digit)
                val popups = buildList {
                    add(KeyDef.Popup.Preview(digit.toString()))
                    if (symbol != null) {
                        add(KeyDef.Popup.Keyboard(symbol, arrayOf(symbol)))
                    }
                }
                KeyDef(
                    KeyDef.Appearance.Text(
                        displayText = digit.toString(),
                        textSize = 21f,
                        border = KeyDef.Appearance.Border.Off,
                        margin = false
                    ),
                    setOf(
                        KeyDef.Behavior.Press(KeyAction.SymAction(KeySym(digit.code)))
                    ),
                    popups.toTypedArray()
                )
            }
        )
    }
}
