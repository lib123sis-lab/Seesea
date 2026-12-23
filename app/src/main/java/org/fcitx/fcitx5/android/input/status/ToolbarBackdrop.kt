// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.status

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeFeatureArt

/** One low-resolution, filtered layer. Never blur buttons, text or a captured editor. */
internal class ToolbarBackdrop private constructor(
    private val pyramid: Pyramid,
    private val veil: Int
) : Drawable() {
    private val layers get() = pyramid.layers
    private val brush = Paint(Paint.FILTER_BITMAP_FLAG)
    private var strength = 0f

    fun setBlur(percent: Int) {
        val next = percent.coerceIn(0, 100) * layers.lastIndex / 100f
        if (next == strength) return
        strength = next
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        // At zero leave the original deck untouched, including the contrast veil.
        if (strength <= 0f) return
        val index = strength.toInt()
        val originalAlpha = brush.alpha
        val alpha = (originalAlpha * strength.coerceAtMost(1f)).toInt()
        brush.alpha = alpha
        canvas.drawBitmap(layers[maxOf(1, index)], null, bounds, brush)
        if (index > 0 && index < layers.lastIndex && strength > index) {
            brush.alpha = ((strength - index) * alpha).toInt()
            canvas.drawBitmap(layers[index + 1], null, bounds, brush)
            brush.alpha = alpha
        }
        brush.color = ColorUtils.setAlphaComponent(veil, alpha * pyramid.coverage / 255)
        canvas.drawRect(bounds, brush)
        brush.alpha = originalAlpha
    }

    override fun setAlpha(alpha: Int) { brush.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { brush.colorFilter = filter; invalidateSelf() }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT

    companion object {
        // Cache a single immutable pyramid, never a drawable with a View callback. A weak
        // reference allows the system to discard it without waiting for the next trim event.
        private class Pyramid(
            val source: Theme, val height: Int, val layers: List<Bitmap>, val coverage: Int
        )
        @Volatile private var cached: java.lang.ref.WeakReference<Pyramid>? = null

        // The sharp original and the blurred levels can have very different local
        // luminance. A single bound against the opposite pole covers all blends.
        internal fun coverageFor(ink: Int, veil: Int): Int {
            val worst = if (veil == Color.WHITE) Color.BLACK else Color.WHITE
            return (40..255 step 5).firstOrNull { opacity ->
                val surface = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(veil, opacity), worst)
                ColorUtils.calculateContrast(ink, surface) >= 4.5
            } ?: 255
        }

        fun load(context: Context, theme: Theme, panelWidth: Int, panelHeight: Int): ToolbarBackdrop? {
            val width = 480
            val height = if (panelWidth > 0 && panelHeight > 0)
                (width * panelHeight / panelWidth).coerceIn(96, 720) else 288
            val veil = if (ColorUtils.calculateLuminance(theme.keyTextColor) > .179) Color.BLACK else Color.WHITE
            if (theme is Theme.Builtin) {
                cached?.get()?.takeIf { it.source === theme && it.height == height }?.let {
                    return ToolbarBackdrop(it, veil)
                }
            }
            val photo = when (theme) {
                is Theme.Custom -> (theme.backgroundImage?.toDrawable() as? BitmapDrawable)?.bitmap
                is Theme.Builtin -> theme.backgroundAsset?.let(ThemeSceneryBackdrop::previewBitmap)
                    ?: ThemeFeatureArt.load(context.resources, theme.name)
                else -> null
            } ?: return null
            // Portrait artwork and planets need a complete silhouette. Photos fill the panel.
            val isolated = theme is Theme.Builtin &&
                (ThemeFeatureArt.familyOf(theme.name) != null ||
                    org.fcitx.fcitx5.android.data.theme.ThemeManager.UniverseThemes.any { it.name == theme.name })
            val dst = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(dst)
            val planet = isolated && ThemeFeatureArt.familyOf(theme.name) == null
            canvas.drawColor(if (planet) Color.BLACK else theme.barColor)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val sx = width.toFloat() / photo.width
            val sy = height.toFloat() / photo.height
            val scale = if (isolated) minOf(sx, sy) * .90f else maxOf(sx, sy)
            val focus = if (!isolated && theme is Theme.Builtin)
                org.fcitx.fcitx5.android.data.theme.GalleryCrop.forPhoto(
                    theme.name, photo.width, photo.height, width, height) else null
            val dx = focus?.left ?: ((width - photo.width * scale) * .5f)
            val dy = focus?.top ?: ((height - photo.height * scale) * .5f)
            canvas.drawBitmap(photo, null, android.graphics.RectF(
                dx, dy, dx + photo.width * scale, dy + photo.height * scale
            ), paint)
            // Build once off the UI thread. Cross-fade adjacent filtered levels during a drag.
            val layers = mutableListOf(dst)
            for (w in intArrayOf(240, 120, 64, 36, 24, 18, 13, 9, 6, 3)) {
                layers += Bitmap.createScaledBitmap(layers.last(), w, (w * height / width).coerceAtLeast(2), true)
            }
            val coverage = coverageFor(theme.keyTextColor, veil)
            val pyramid = Pyramid(theme, height, layers, coverage)
            if (theme is Theme.Builtin) {
                cached = java.lang.ref.WeakReference(pyramid)
            }
            return ToolbarBackdrop(pyramid, veil)
        }
    }
}
