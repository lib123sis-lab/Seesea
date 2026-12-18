/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/** Literal digits printed by the number page (ASCII digits and numeric keypad syms). */
internal object NumberPageDigits {

    fun digitForSym(sym: Int): Char? = when (sym) {
        in 0x30..0x39 -> ('0' + (sym - 0x30))
        in 0xffb0..0xffb9 -> ('0' + (sym - 0xffb0))
        else -> null
    }
}
