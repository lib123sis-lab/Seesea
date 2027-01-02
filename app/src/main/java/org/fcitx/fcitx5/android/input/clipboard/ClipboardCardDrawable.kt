// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.data.theme.Theme

/** Small theme-specific accents stay behind clipboard content; no independent animation loop. */
internal class ClipboardCardDrawable(private val theme: Theme, private val radius: Float, private val density: Float) : Drawable() {
    private val area = RectF()
    private val clip = Path()
    private val mark = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val kind = when {
        PenguinTheme.isPenguin(theme) -> 2
        else -> 0
    }
    private val base = if (org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive)
        ColorUtils.setAlphaComponent(theme.clipboardEntryColor, 185) else theme.clipboardEntryColor
    // Decorative artwork is independent of the keyboard selection colour.
    private val accent = ((theme as? Theme.Runtime)?.source ?: theme).accentKeyBackgroundColor
    private var gradient: Shader? = null

    override fun onBoundsChange(bounds: Rect) {
        area.set(bounds)
        clip.reset()
        clip.addRoundRect(area, radius, radius, Path.Direction.CW)
        gradient = if (kind == 0 || area.width() <= 0 || area.height() <= 0) null else LinearGradient(area.left, area.top, area.right, area.bottom,
            ColorUtils.blendARGB(base, accent, if (theme.isDark) 0.08f else 0.06f), base, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.color = base
        paint.shader = gradient
        canvas.drawRoundRect(area, radius, radius, paint)
        paint.shader = null
        if (kind == 0 || area.width() <= 0 || area.height() <= 0) return
        canvas.save()
        canvas.clipPath(clip)
        val width = minOf(48f * density, area.width() * 0.25f)
        val height = minOf(24f * density, area.height() * 0.42f)
        val right = area.right - 5f * density
        val bottom = area.bottom - 4f * density
        paint.strokeWidth = maxOf(1f, density)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = ColorUtils.setAlphaComponent(accent, if (theme.isDark) 55 else 32)
        mark.reset()
        when (kind) {
            1 -> { // Open-page lines and blue reflected light.
                paint.style = Paint.Style.STROKE
                mark.moveTo(right - width, bottom - height * 0.35f)
                mark.quadTo(right - width * 0.48f, bottom - height, right, bottom - height * 0.35f)
                mark.moveTo(right - width, bottom - height * 0.12f)
                mark.quadTo(right - width * 0.48f, bottom - height * 0.75f, right, bottom - height * 0.12f)
                canvas.drawPath(mark, paint)
            }
            2 -> { // Two restrained reflections along an icy-water surface.
                paint.style = Paint.Style.STROKE
                mark.moveTo(right - width, bottom - height * 0.58f)
                mark.cubicTo(right - width * 0.75f, bottom - height, right - width * 0.35f, bottom, right, bottom - height * 0.45f)
                mark.moveTo(right - width * 0.8f, bottom - height * 0.18f)
                mark.cubicTo(right - width * 0.6f, bottom - height * 0.48f, right - width * 0.3f, bottom + height * 0.1f, right, bottom - height * 0.18f)
                canvas.drawPath(mark, paint)
            }
            3 -> { // A single leaf silhouette with a quiet pink edge.
                paint.style = Paint.Style.FILL
                mark.moveTo(right - width * 0.82f, bottom)
                mark.cubicTo(right - width * 0.75f, bottom - height, right - width * 0.23f, bottom - height, right, bottom - height)
                mark.cubicTo(right - width * 0.13f, bottom - height * 0.12f, right - width * 0.47f, bottom + height * 0.08f, right - width * 0.82f, bottom)
                mark.close()
                canvas.drawPath(mark, paint)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(right - width * 0.78f, bottom - height * 0.08f, right - width * 0.1f, bottom - height * 0.84f, paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
