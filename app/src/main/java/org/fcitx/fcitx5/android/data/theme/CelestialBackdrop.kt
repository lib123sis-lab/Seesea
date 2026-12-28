// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.SystemClock
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Draw only inside the existing deck. A hidden ImageView stops drawing, hence stops the clock. */
internal class CelestialBackdrop(base: Drawable, body: String, private val asset: String,
    internal val animate: Boolean = true, private val poster: Bitmap? = null) :
    DrawableWrapper(base) {
    companion object {
        // Day/night changes can copy a built-in palette. Match immutable identity only,
        // excluding user themes which happen to be named after a planet.
        fun isUniverse(theme: Theme) = theme is Theme.Builtin && theme.backgroundAsset != null &&
            ThemeManager.UniverseThemes.any { it.name == theme.name && it.backgroundAsset == theme.backgroundAsset }

        fun enabled(theme: Theme, style: KeycapStyle, allowMotion: Boolean) =
            allowMotion && style.celestialMotion && isUniverse(theme)
    }

    private var frameDelay = 42L
    private var nextPolicyCheck = 0L

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        if (!visible) {
            unscheduleSelf(frame)
            imageJob?.cancel()
            imageJob = null
            if (image == null) requested = false
            previous = 0L
        }
        nextPolicyCheck = 0L
        return super.setVisible(visible, restart)
    }
    private val field = SiderealField[body]
    private val planet by lazy(LazyThreadSafetyMode.NONE) {
        CelestialOrbit[body]?.let { PlanetRenderer(body, it) }
    }
    private val fieldPaint = field?.let { Paint(Paint.FILTER_BITMAP_FLAG) }
    private var image: Bitmap? = null
    private var requested = false
    private var imageJob: Job? = null
    private var previous = 0L
    private var elapsed = 0L
    private val frame = Runnable { invalidateSelf() }

    /** Gallery cards share one clock. Never arm the full keyboard's frame callbacks here. */
    internal fun drawGallery(canvas: Canvas, seconds: Double) {
        super.draw(canvas)
        if (poster != null && !bounds.isEmpty) render(canvas, poster, seconds)
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)
        // Static snapshots have no attached host.
        if (poster != null && !bounds.isEmpty) {
            render(canvas, poster, 0.0)
            return
        }
        val host = callback as? View ?: return
        if (!isVisible || !host.isShown || host.windowVisibility != View.VISIBLE || bounds.isEmpty) return
        if (host is KeyboardBackdropImage && !host.sessionActive) return
        val photo = image
        if (photo == null) {
            if (!requested) {
                requested = true
                imageJob = CoroutineScope(Dispatchers.Main).launch {
                    image = withContext(Dispatchers.IO) { ThemeSceneryBackdrop.previewBitmap(asset) }
                    imageJob = null
                    invalidateSelf()
                }
            }
            return
        }
        if (!animate) {
            render(canvas, photo, 0.0)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now >= nextPolicyCheck) {
            nextPolicyCheck = now + 2000L
            val power = host.context.getSystemService(android.os.PowerManager::class.java)
            if (!power.isInteractive) {
                unscheduleSelf(frame)
                previous = 0L
                nextPolicyCheck = 0L
                return
            }
            val saver = power.isPowerSaveMode
            val reduced = org.fcitx.fcitx5.android.design.MotionSpec.reduceMotion(host.context) ||
                (saver && org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs.disableAnimations(host.context))
            val constrained = !reduced && (saver || ScenePower.constrained(host.context))
            frameDelay = SceneFramePolicy.intervalMs(!reduced, constrained)
        }
        val interval = (host as? KeyboardBackdropImage)?.typingBudget?.interval(frameDelay, now, ThemeManager.glassActive) ?: frameDelay
        if (interval <= 0L) previous = 0L
        else if (SceneFramePolicy.due(previous, now, interval)) {
            if (previous != 0L) elapsed += (now - previous).coerceIn(0L, 100L)
            previous = now
        }
        render(canvas, photo, elapsed / 1000.0)
        unscheduleSelf(frame)
        if (interval > 0) scheduleSelf(frame, previous + interval)
    }

    internal fun render(canvas: Canvas, photo: Bitmap, time: Double) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val save = canvas.save()
        canvas.clipRect(bounds)
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        if (field != null && fieldPaint != null) field.draw(canvas, photo, fieldPaint, time, w, h)
        else planet?.draw(canvas, photo, time, w, h)
        canvas.restoreToCount(save)
    }
}
