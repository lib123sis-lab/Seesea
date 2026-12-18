/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.picker.PickerData

/**
 * G119: the symbol a long press on the 26-key digit row commits for each digit.
 *
 * The mapping is derived from the ?123 page instead of being copied: the first category of
 * [PickerData.Symbol] starts with the digit row `1 … 0` and is followed immediately by the symbol
 * row `! @ # $ % ^ & * ( )`. Reading those two rows keeps the digit row's long-press panel and the
 * symbol page in sync by construction, so neither can drift when the other changes.
 */
object NumberRowSymbols {

    /** Digits in keyboard order; index i pairs with [symbolPageRow]`[i]`. */
    private const val DIGITS = "1234567890"

    /** The digit row and the symbol row directly below it on the first ?123 page. */
    private const val ROW_SIZE = DIGITS.length

    /** First category of the ?123 page: the digit row followed by the symbol row. */
    private val symbolPage: List<String> by lazy {
        PickerData.Symbol.first().second.toList()
    }

    private val symbols: Map<Char, String> by lazy {
        DIGITS.toList().zip(symbolPageRow()).toMap()
    }

    /**
     * The symbol row paired with `1 … 0` on the ?123 page, in keyboard order.
     * Kept public so consistency checks and tests do not have to duplicate the slicing logic.
     */
    fun symbolPageRow(): List<String> =
        symbolPage.drop(ROW_SIZE).take(ROW_SIZE)

    /**
     * The symbol shown by the long-press panel of [digit], or `null` when [digit] is not one of
     * the row's digits (`1`–`9`, `0`).
     */
    fun symbolFor(digit: Char): String? = symbols[digit]

    /**
     * Whether [symbolPageRow] is exactly the symbol row of the ?123 page this object maps onto.
     * Pass a row extracted from the picker data (or from a test fixture) to prove both places agree.
     */
    fun isConsistentWith(symbolPageRow: List<String>): Boolean =
        symbolPageRow.size == ROW_SIZE &&
            DIGITS.indices.all { index -> symbolFor(DIGITS[index]) == symbolPageRow[index] }
}
