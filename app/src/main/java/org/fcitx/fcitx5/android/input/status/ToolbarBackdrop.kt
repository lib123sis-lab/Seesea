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
    private val layer: Layer,
    private val veil: Int
) : Drawable() {
    private val brush = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun draw(canvas: Canvas) {
        val alpha = brush.alpha
        canvas.drawBitmap(layer.bitmap, null, bounds, brush)
        brush.color = ColorUtils.setAlphaComponent(veil, alpha * layer.coverage / 255)
        canvas.drawRect(bounds, brush)
        brush.alpha = alpha
    }

    override fun setAlpha(alpha: Int) { brush.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { brush.colorFilter = filter; invalidateSelf() }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT

    companion object {
        // Only keep the final filtered bitmap. Drawables have per-view callbacks.
        private class Layer(
            val source: Theme, val height: Int, val bitmap: Bitmap, val coverage: Int
        )
        @Volatile private var cached: java.lang.ref.WeakReference<Layer>? = null

        // Bound contrast against even the brightest or darkest part of a photo.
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
            // Progressive filtering preserves the existing default finish without aliasing.
            var filtered = dst
            for (w in intArrayOf(240, 120, 64, 36, 24, 18)) {
                filtered = Bitmap.createScaledBitmap(filtered, w, (w * height / width).coerceAtLeast(2), true)
            }
            val layer = Layer(theme, height, filtered, coverageFor(theme.keyTextColor, veil))
            if (theme is Theme.Builtin) {
                cached = java.lang.ref.WeakReference(layer)
            }
            return ToolbarBackdrop(layer, veil)
        }
    }
}
