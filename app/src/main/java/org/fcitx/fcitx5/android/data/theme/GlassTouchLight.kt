// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.View

/** A short touch highlight: it has no timer or animation while the user is idle. */
internal class GlassTouchLight(private val view: View) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Path()
    private val bounds = RectF()
    private var level = 0f
    private var animation: ValueAnimator? = null

    private fun allowed() = GlassPolicy.motionActive(
        ThemeManager.glassActive,
        Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled(),
        view.isAttachedToWindow && view.isShown
    )

    fun press(x: Float, y: Float) {
        if (!allowed() || view.width <= 0 || view.height <= 0) return
        val radius = maxOf(view.width, view.height).toFloat().coerceAtLeast(1f)
        paint.shader = RadialGradient(x, y, radius, 0x60ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        bounds.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        val corner = 8f * view.resources.displayMetrics.density
        outline.reset()
        outline.addRoundRect(bounds, corner, corner, Path.Direction.CW)
        // A fast tap can be released before the first animator frame.
        level = maxOf(level, .4f)
        view.invalidate()
        animateTo(1f, 80L)
    }

    fun release() {
        if (level == 0f) { stop(); return }
        if (!allowed()) { stop(); return }
        animateTo(0f, 120L)
    }

    private fun animateTo(target: Float, durationMs: Long) {
        animation?.cancel()
        animation = ValueAnimator.ofFloat(level, target).apply {
            duration = durationMs
            addUpdateListener {
                if (!allowed()) { stop(); return@addUpdateListener }
                level = it.animatedValue as Float
                view.invalidate()
            }
            start()
        }
    }

    fun draw(canvas: Canvas) {
        if (level <= 0f || !allowed()) return
        paint.alpha = (level * 96).toInt().coerceIn(0, 96)
        canvas.save()
        canvas.clipPath(outline)
        canvas.drawRect(bounds, paint)
        canvas.restore()
    }

    fun stop() {
        animation?.cancel()
        animation = null
        level = 0f
        paint.shader = null
        view.invalidate()
    }
}
