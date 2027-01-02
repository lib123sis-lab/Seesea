// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.Drawable
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import androidx.core.graphics.ColorUtils

/** Stable backup ids. Relief affects only the painted key, never layout or input bounds. */
internal enum class KeycapProfile(val id: Int, val pressedScale: Float, val radiusDp: Float) {
    DEFAULT(0, .94f, 4f), MECHANICAL(1, .97f, 4f), SOFT(2, .96f, 8f), ROUND(3, .89f, 64f);

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: DEFAULT
    }

    fun surface(color: Int, radius: Float, x: Int, y: Int, density: Float,
                style: KeycapStyle, glass: Boolean): Drawable {
        val dp = density.toInt().coerceAtLeast(1)
        fun mix(rgb: Int, amount: Float) = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(color, rgb, amount), color ushr 24)
        val bright = mix(-1, .14f)
        val shaded = mix(0xff0c1827.toInt(), .13f)
        fun cap(corner: Float, vararg colors: Int) =
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply { cornerRadius = corner }
        val face = when (this) {
            MECHANICAL -> {
                val depth = ((if (style.option(0)) 2.5f else 5f) * density).toInt()
                fun stepped(travel: Int) = LayerDrawable(arrayOf(
                    cap(radius, shaded, mix(0xff111c26.toInt(), .49f)),
                    cap(radius * .72f, bright, color, color)
                )).apply {
                    setLayerInset(1, dp, dp + travel, dp, depth - travel)
                }
                StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), stepped(depth - dp))
                    addState(intArrayOf(), stepped(0))
                }
            }
            SOFT -> {
                val high = style.option(0)
                val light = if (style.option(1)) GradientDrawable.Orientation.TR_BL
                    else GradientDrawable.Orientation.TL_BR
                GradientDrawable(light, intArrayOf(mix(-1, if (high) .68f else .38f), bright, color,
                    mix(0xff101f30.toInt(), if (high) .35f else .16f))).apply { cornerRadius = radius }
            }
            ROUND -> cap(radius, bright, color, mix(0xff101f30.toInt(), .06f))
            DEFAULT -> cap(radius, color, color)
        }
        val base = InsetDrawable(face, x, y, x, y)
        val coated = if (glass) glassCapSurface(base, radius, dp, x, y,
            ColorUtils.calculateLuminance(color) < .35) else base
        return style.shape(coated, x, y)
    }
}

// Restrict the paint and ripple together, leaving wide keys legible and touch targets intact.
internal fun KeycapStyle.shape(base: Drawable, x: Int, y: Int): Drawable {
    if (!circle) return base
    return object : DrawableWrapper(base) {
        override fun onBoundsChange(bounds: Rect) {
            val gap = ((bounds.height() - bounds.width()) / 2 + x - y).coerceAtLeast(0)
            super.onBoundsChange(Rect(bounds.left, bounds.top + gap, bounds.right, bounds.bottom - gap))
        }
    }
}
