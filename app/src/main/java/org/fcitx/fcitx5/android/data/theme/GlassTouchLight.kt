// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.View

/** A short touch highlight: it has no timer or animation while the user is idle. */
internal class GlassTouchLight(private val view: View) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val corner = 8f * view.resources.displayMetrics.density
    private var x = 0f
    private var y = 0f
    private var pressed = false
    private var releasedAt = 0L
    private val gradientTransform = android.graphics.Matrix()
    private var dirty = false
    private val fadeMs = 72L

    fun press(x: Float, y: Float) {
        if (!GlassPolicy.motionActive(ThemeManager.glassActive,
                Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled(),
                view.isAttachedToWindow && view.isShown)) return
        this.x = x
        this.y = y
        pressed = true
        dirty = true
        view.invalidate()
    }

    fun release() {
        if (!pressed) return
        pressed = false
        releasedAt = android.os.SystemClock.uptimeMillis()
        view.invalidate()
    }

    fun draw(canvas: Canvas) {
        if (!pressed && releasedAt == 0L) return
        val elapsed = android.os.SystemClock.uptimeMillis() - releasedAt
        if (!ThemeManager.glassActive || (!pressed && elapsed >= fadeMs)) {
            stop()
            return
        }
        if (dirty || bounds.width() != view.width.toFloat() || bounds.height() != view.height.toFloat()) {
            // Reposition the existing highlight. A new shader per tap also forces
            // a new native allocation when several thumbs overlap.
            if (paint.shader == null || bounds.width() != view.width.toFloat() || bounds.height() != view.height.toFloat()) {
                bounds.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
                paint.shader = RadialGradient(0f, 0f, maxOf(bounds.width(), bounds.height(), 1f),
                    0x60ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            gradientTransform.setTranslate(x, y)
            paint.shader?.setLocalMatrix(gradientTransform)
            dirty = false
        }
        paint.alpha = if (pressed) 96 else (96 * (fadeMs - elapsed) / fadeMs).toInt()
        canvas.drawRoundRect(bounds, corner, corner, paint)
        if (!pressed) view.postInvalidateOnAnimation()
    }

    fun stop() {
        pressed = false
        releasedAt = 0L
        // Keep the small shader with the key for its next press.
    }
}
