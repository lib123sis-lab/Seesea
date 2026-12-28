// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable.Orientation
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs
import org.fcitx.fcitx5.android.design.MotionSpec
import org.fcitx.fcitx5.android.ui.common.ContrastCheck
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The palette and its direction stay fixed. Two soft washes follow a closed path across the deck. */
internal class GradientBackdrop(theme: Theme.Builtin, private val allowMotion: Boolean) : Drawable() {
    private val stops = requireNotNull(theme.gradientColors).toIntArray()
    private val base = Paint(Paint.DITHER_FLAG)
    // Keep the moving highlights below white captions on dark presets. Give pale presets
    // chroma in the trailing wash so the movement survives the translucent keys and glass.
    private val light = wash(ContrastCheck.mix(stops.first(), 0xffffff, if (theme.isDark) 28 else 80), 170)
    private val depth = wash(
        if (theme.isDark) ContrastCheck.mix(stops.last(), 0, 68)
        else ContrastCheck.mix(stops.last(), theme.accentKeyBackgroundColor, 47),
        188
    )
    private val flow: GradientFlow

    init {
        val directions = Orientation.values()
        val direction = directions[theme.gradientOrientation.coerceIn(directions.indices)]
        val dx = when (direction) {
            Orientation.TL_BR, Orientation.LEFT_RIGHT, Orientation.BL_TR -> 1f
            Orientation.TR_BL, Orientation.RIGHT_LEFT, Orientation.BR_TL -> -1f
            else -> 0f
        }
        val dy = when (direction) {
            Orientation.TL_BR, Orientation.TOP_BOTTOM, Orientation.TR_BL -> 1f
            Orientation.BR_TL, Orientation.BOTTOM_TOP, Orientation.BL_TR -> -1f
            else -> 0f
        }
        // Normalized coordinates keep gradients identical on narrow, split and landscape keyboards.
        base.shader = LinearGradient(.5f - .5f * dx, .5f - .5f * dy, .5f + .5f * dx, .5f + .5f * dy,
            stops, null, Shader.TileMode.CLAMP)
        flow = GradientFlow(theme.name, dx, dy)
    }

    private var elapsed = 0L
    private var previous = 0L
    private var checkAt = 0L
    private var interval = 0L
    private var glass = false
    private var scheduled = false
    private val frame = Runnable {
        scheduled = false
        if (isVisible) invalidateSelf()
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        if (!visible || restart) {
            if (scheduled) unscheduleSelf(frame)
            scheduled = false
            previous = 0L
            checkAt = 0L
        }
        if (restart) elapsed = 0L
        return super.setVisible(visible, restart)
    }

    private fun advance(host: KeyboardBackdropImage) {
        val now = SystemClock.uptimeMillis()
        if (now >= checkAt) {
            val ctx = host.context
            val power = ctx.getSystemService(PowerManager::class.java)
            interval = when {
                !power.isInteractive || MotionSpec.reduceMotion(ctx) || PowerSavePrefs.animationsPaused(ctx) -> 0L
                ScenePower.constrained(ctx) || power.isPowerSaveMode -> 125L
                else -> 50L
            }
            glass = ThemeManager.glassActive
            checkAt = now + 2000L
        }
        if (interval == 0L) {
            previous = 0L
            return
        }
        val delay = host.typingBudget.interval(interval, now, glass)
        if (SceneFramePolicy.due(previous, now, delay)) {
            if (previous > 0) elapsed += (now - previous).coerceIn(0L, 200L)
            previous = now
        }
        if (!scheduled) {
            scheduled = true
            scheduleSelf(frame, previous + delay)
        }
    }

    override fun draw(canvas: Canvas) {
        val host = callback as? KeyboardBackdropImage
        if (allowMotion && isVisible && !bounds.isEmpty && host != null && host.sessionActive &&
            host.isAttachedToWindow && host.isShown && host.windowVisibility == View.VISIBLE) {
            advance(host)
        }
        drawGallery(canvas, elapsed * .001)
    }

    /** Gallery thumbnails use their shared clock and never schedule an independent frame. */
    internal fun drawGallery(canvas: Canvas, seconds: Double) {
        val rect = bounds
        if (rect.isEmpty || alpha == 0) return
        flow.sample(if (allowMotion) seconds else 0.0)
        val save = canvas.save()
        canvas.clipRect(rect)
        canvas.translate(rect.left.toFloat(), rect.top.toFloat())
        canvas.scale(rect.width().toFloat(), rect.height().toFloat())
        canvas.drawRect(0f, 0f, 1f, 1f, base)
        // Transform the canvas instead of invalidating the native shader's local matrix each frame.
        drawWash(canvas, depth, 1f - flow.x, 1f - flow.y, .58f, .57f)
        drawWash(canvas, light, flow.x, flow.y, .44f, .57f)
        canvas.restoreToCount(save)
    }

    private fun drawWash(canvas: Canvas, paint: Paint, x: Float, y: Float, rx: Float, ry: Float) {
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.scale(rx, ry)
        canvas.drawRect(-1f, -1f, 1f, 1f, paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {
        if (base.alpha == alpha) return
        base.alpha = alpha
        light.alpha = alpha
        depth.alpha = alpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = base.alpha

    override fun setColorFilter(filter: ColorFilter?) {
        if (base.colorFilter === filter) return
        base.colorFilter = filter
        light.colorFilter = filter
        depth.colorFilter = filter
        invalidateSelf()
    }

    override fun getColorFilter(): ColorFilter? = base.colorFilter

    @Deprecated("Required on older Android releases")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        fun wash(color: Int, opacity: Int): Paint = Paint(Paint.DITHER_FLAG).apply {
            // A smoothstep alpha profile avoids a bright center dot and visible rings at the edge.
            val rgb = color and 0xffffff
            val colors = IntArray(13) { index ->
                val t = 1f - index / 12f
                rgb or ((opacity * t * t * (3f - 2f * t) + .5f).toInt() shl 24)
            }
            shader = RadialGradient(0f, 0f, 1f, colors, null, Shader.TileMode.CLAMP)
        }
    }
}

/** Stable per-preset phase, speed and direction. The same timestamp gives the same frame on every host. */
internal class GradientFlow(name: String, dx: Float, dy: Float) {
    private val seed = name.hashCode()
    val period = 6.4 + .3 * (seed and 7)
    private val phase = (seed ushr 8 and 255) * PI / 128.0
    private val speed = (if (seed and 8 == 0) 2.0 else -2.0) * PI / period
    private val scale = if (dx != 0f && dy != 0f) .70710677f else 1f
    private val alongX = dx * scale
    private val alongY = dy * scale
    private var last = Double.NaN
    var x = .5f
        private set
    var y = .5f
        private set

    fun sample(seconds: Double) {
        if (seconds == last) return
        last = seconds
        val angle = phase + seconds * speed
        val along = .33f * cos(angle).toFloat()
        val across = .43f * sin(angle).toFloat()
        x = .5f + along * alongX + across * alongY
        y = .5f + along * alongY - across * alongX
    }
}
