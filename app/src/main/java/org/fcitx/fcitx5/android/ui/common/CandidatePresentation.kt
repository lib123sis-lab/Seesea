/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import org.fcitx.fcitx5.android.data.theme.Theme

/**
 * AES-5 / UNI-1: the one candidate surface used by the horizontal strip, the expanded grid and
 * the floating candidate window. Keeping the state list here means all three surfaces light up
 * with the same pressed/selected colors and none of them hardcodes a color.
 *
 * Add states in this order: pressed must win over selected so a tap on the already-active
 * candidate still gives touch feedback.
 */
fun candidateSurfaceDrawable(theme: Theme, local: Boolean = false): Drawable = StateListDrawable().apply {
    addState(
        intArrayOf(android.R.attr.state_pressed),
        ColorDrawable(theme.keyPressHighlightColor)
    )
    // No candidate is tinted for being current: every chip keeps the same surface so the
    // bar cannot look like one item is "more selected" than its neighbours.
    addState(
        intArrayOf(android.R.attr.state_selected),
        ColorDrawable(android.graphics.Color.TRANSPARENT)
    )
    addState(
        intArrayOf(android.R.attr.state_activated),
        ColorDrawable(android.graphics.Color.TRANSPARENT)
    )
}
