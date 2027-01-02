// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/** Shared key and panel edge. Keep labels and handwriting strokes outside the translucent layer. */
internal fun Theme.glassKeySurface(
    base: Drawable, radius: Float, stroke: Int, horizontal: Int = 0, vertical: Int = 0
): Drawable = glassCapSurface(base, radius, stroke, horizontal, vertical, isDark)

internal fun glassCapSurface(
    base: Drawable, radius: Float, stroke: Int, horizontal: Int, vertical: Int, isDark: Boolean
): Drawable {
    val sheen = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        if (isDark) intArrayOf(0x36ffffff, 0x08ffffff, 0x16000000, 0x20ffffff)
        else intArrayOf(0x77ffffff, 0x18ffffff, 0x10243755, 0x55ffffff)
    ).apply {
        cornerRadius = radius
        setStroke(stroke, if (isDark) 0x38ffffff else 0x75ffffff)
    }
    return LayerDrawable(arrayOf(base, sheen)).apply {
        paddingMode = LayerDrawable.PADDING_MODE_STACK
        setLayerInset(1, horizontal, vertical, horizontal, vertical)
    }
}
