// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import org.fcitx.fcitx5.android.design.MotionSpec

/** Moves the existing cropped surface only. No extra bitmap, media decoder or per-frame blur. */
internal class PhotoDrift(still: Drawable) : DrawableWrapper(still) {
    private var elapsed = 0L
    private var previous = 0L
    private var checkAt = 0L
    private var queued = false
    private val frame = Runnable {
        queued = false
        invalidateSelf()
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        if (!visible) {
            unscheduleSelf(frame)
            queued = false
            previous = 0L
        }
        if (restart) elapsed = 0L
        checkAt = 0L
        return super.setVisible(visible, restart)
    }

    override fun draw(canvas: Canvas) {
        val host = callback as? View ?: return super.draw(canvas)
        if (!isVisible || bounds.isEmpty || !host.isAttachedToWindow || !host.isShown ||
            host.windowVisibility != View.VISIBLE || (host is KeyboardBackdropImage && !host.sessionActive)) {
            previous = 0L
            return super.draw(canvas)
        }
        val now = SystemClock.uptimeMillis()
        if (now >= checkAt) {
            val ctx = host.context
            val power = ctx.getSystemService(PowerManager::class.java)
            if (!power.isInteractive || power.isPowerSaveMode || ScenePower.constrained(ctx) ||
                MotionSpec.reduceMotion(ctx)) {
                previous = 0L
                return super.draw(canvas)
            }
            checkAt = now + 2000L
        }
        val interval = (host as? KeyboardBackdropImage)?.typingBudget
            ?.interval(PERIOD_MS, now, ThemeManager.glassActive) ?: PERIOD_MS
        if (SceneFramePolicy.due(previous, now, interval)) {
            if (previous > 0) elapsed += (now - previous).coerceIn(0L, 200L)
            previous = now
        }
        if (!queued) {
            queued = true
            scheduleSelf(frame, previous + interval)
        }
        val checkpoint = canvas.save()
        canvas.clipRect(bounds)
        canvas.translate(bounds.width() * SceneFramePolicy.photoOffset(elapsed), 0f)
        canvas.scale(1.04f, 1.04f, bounds.exactCenterX(), bounds.exactCenterY())
        super.draw(canvas)
        canvas.restoreToCount(checkpoint)
    }

    private companion object {
        const val PERIOD_MS = 66L
    }
}
