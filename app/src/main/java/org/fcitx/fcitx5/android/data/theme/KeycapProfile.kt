// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.SweepGradient
import android.graphics.PixelFormat
import android.graphics.ColorFilter
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Canvas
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

    fun material(base: Int, function: Boolean = false): Int = when (this) {
        DEFAULT -> base
        MECHANICAL -> if (function) 0xff253543.toInt() else 0xff394451.toInt()
        SOFT -> if (function) 0xffccd9e3.toInt() else 0xfff6f1e8.toInt()
        ROUND -> if (function) 0xffc1d8ed.toInt() else 0xfff5f9ff.toInt()
    }

    fun legend(original: Int): Int = when (this) {
        DEFAULT -> original
        MECHANICAL -> 0xfffbf9ee.toInt()
        SOFT, ROUND -> 0xff192937.toInt()
    }

    fun surface(color: Int, radius: Float, x: Int, y: Int, density: Float,
                style: KeycapStyle, glass: Boolean): Drawable {
        val dp = density.toInt().coerceAtLeast(1)
        fun mix(rgb: Int, amount: Float) = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(color, rgb, amount), color ushr 24)
        val bright = mix(-1, .14f)
        fun cap(corner: Float, vararg colors: Int) =
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply { cornerRadius = corner }
        val face = when (this) {
            MECHANICAL -> {
                val depth = ((if (style.option(0)) 2.5f else 5f) * density).toInt()
                val side = (density * 1.65f).toInt().coerceAtLeast(1)
                val rim = mix(0xff070e16.toInt(), .56f)
                val floor = mix(0xff070e16.toInt(), .82f)
                val top = mix(-1, .24f)
                fun stepped(travel: Int) = LayerDrawable(arrayOf(
                    Bevel(radius, top, color, rim, floor),
                    cap(radius * .72f, top, color, color).apply {
                        setStroke(1, mix(-1, .19f))
                    }
                )).apply {
                    setLayerInset(0, 0, travel, 0, 0)
                    setLayerInset(1, side, dp + travel, side, depth - travel)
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
                val lift = if (high) 3 * dp else 2 * dp
                val offset = if (style.option(1)) -dp else dp
                LayerDrawable(arrayOf(
                    cap(radius, color, mix(0xff263748.toInt(), .38f)),
                    GradientDrawable(light, intArrayOf(mix(-1, .85f), bright, color,
                        mix(0xff253544.toInt(), if (high) .29f else .17f))).apply { cornerRadius = radius }
                )).apply {
                    setLayerInset(0, maxOf(0, offset), dp, maxOf(0, -offset), 0)
                    setLayerInset(1, maxOf(0, -offset), 0, maxOf(0, offset), lift)
                }
            }
            ROUND -> LayerDrawable(arrayOf(
                cap(radius, bright, mix(0xff233646.toInt(), .34f)),
                cap(radius, mix(-1, .85f), color, mix(0xff354a63.toInt(), .14f)).apply {
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    setGradientCenter(.32f, .23f)
                    gradientRadius = 35f * density
                }
            )).apply { setLayerInset(1, 0, 0, 0, dp) }
            DEFAULT -> cap(radius, color, color)
        }
        val base = InsetDrawable(face, x, y, x, y)
        val coated = if (glass) glassCapSurface(base, radius, dp, x, y,
            ColorUtils.calculateLuminance(color) < .35) else base
        return style.shape(coated, x, y)
    }
}

/** A solid foot with angled corners. Build the side facets only when the key is resized. */
private class Bevel(
    private val radius: Float,
    top: Int, left: Int, right: Int, bottom: Int
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colors = intArrayOf(right, right, bottom, bottom, left, left, top, top, right)
    private val frame = RectF()

    override fun onBoundsChange(bounds: Rect) {
        frame.set(bounds)
        if (bounds.isEmpty) return
        val cx = frame.centerX()
        val cy = frame.centerY()
        val angle = (kotlin.math.atan2(frame.height(), frame.width()) / (2 * Math.PI)).toFloat()
        val edge = minOf(.003f, angle / 2, (.25f - angle) / 2)
        paint.shader = SweepGradient(cx, cy, colors, floatArrayOf(
            0f, angle - edge, angle + edge, .5f - angle - edge, .5f - angle + edge,
            .5f + angle - edge, .5f + angle + edge, 1f - angle - edge, 1f - angle + edge
        ))
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(frame, radius, radius, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }
    override fun setColorFilter(filter: ColorFilter?) {
        paint.colorFilter = filter
        invalidateSelf()
    }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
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
