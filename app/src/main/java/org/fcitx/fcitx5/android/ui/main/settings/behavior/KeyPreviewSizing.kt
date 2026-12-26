// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.input.keyboard.KeyboardDensityPolicy
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import kotlin.math.roundToInt

/** Fit the docked keyboard to the measured editor pane, without scaling the gesture views. */
internal class KeyPreviewSizing(
    widthPx: Int, displayWidthPx: Int, private val density: Float,
    keyboardHeightPx: Int, rows: Int, sidePx: Int, bottomPx: Int, liftDp: Int
) {
    private val scale = (widthPx.toFloat() / displayWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
    private fun dp(value: Int) = (value * density).roundToInt()
    private fun scaled(px: Int) = (px * scale).roundToInt()

    // Keep a fifth row usable, but don't let a tall display or a custom drag fill the editor.
    val keysHeightPx = scaled(keyboardHeightPx)
        .coerceAtMost(dp(minOf(rows, 4) * DesignTokens.Size.touchTarget))
        .coerceAtLeast(dp(36 * rows))
    private val minWidth = (KeyboardDensityPolicy.MIN_USABLE_WIDTH_DP * density).roundToInt()
    val sidePaddingPx = scaled(sidePx).coerceAtMost((widthPx - minWidth).coerceAtLeast(0) / 2)

    private val liftPx = dp(liftDp)
    val liftHeightPx = scaled(if (liftDp == 0) bottomPx else liftPx)
        .coerceIn(dp(if (liftDp >= LiftTools.MIN_HEIGHT) 36 else 24), dp(DesignTokens.Size.touchTarget))

    // LiftBar.shortcut uses CENTER_INSIDE with 3dp above and below the intrinsic drawable.
    fun liftIconHeightPx(intrinsicPx: Int) =
        scaled(minOf(intrinsicPx, liftPx - 2 * dp(3))).coerceIn(1, liftHeightPx)
}
