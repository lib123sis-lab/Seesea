// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import androidx.appcompat.widget.AppCompatImageView
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs
import org.fcitx.fcitx5.android.data.theme.BackdropFinish
import org.fcitx.fcitx5.android.data.theme.CelestialBackdrop
import org.fcitx.fcitx5.android.data.theme.GradientBackdrop
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.ScenePower
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.design.MotionSpec
import kotlin.math.roundToInt

/** One low-rate clock per category, independent of the active IME's animation settings. */
internal class GallerySceneClock : RecyclerView.OnScrollListener(), Runnable {
    private val cards = mutableSetOf<GallerySceneView>()
    private var list: RecyclerView? = null
    private var previous = 0L
    private var elapsed = 0L
    private var sampleAt = 0L
    private var allowed = false
    private var waitingForVisibility = false
    private val rect = Rect()

    fun attach(card: GallerySceneView) {
        val host = generateSequence(card.parent) { it.parent }.filterIsInstance<RecyclerView>().firstOrNull() ?: return
        if (list !== host) {
            list?.removeOnScrollListener(this)
            list = host
            host.addOnScrollListener(this)
        }
        if (cards.add(card)) refresh()
    }

    fun detach(card: GallerySceneView) {
        if (!cards.remove(card)) return
        card.pause()
        if (cards.isEmpty()) {
            stop()
            list?.removeOnScrollListener(this)
            list = null
        }
    }

    private fun stop() {
        list?.removeCallbacks(this)
        waitingForVisibility = false
        previous = 0L
        sampleAt = 0L
        cards.forEach { it.pause() }
    }

    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) = refresh()

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = resumeIfVisible()

    // A nested parent may scroll the list back on screen without scrolling
    // the RecyclerView itself. Its first draw can wake a dormant clock.
    fun resumeIfVisible() {
        if (waitingForVisibility) refresh()
    }

    fun refresh() {
        val host = list ?: return
        waitingForVisibility = false
        host.removeCallbacks(this)
        if (host.scrollState == RecyclerView.SCROLL_STATE_IDLE) host.post(this) else stop()
    }

    override fun run() {
        val host = list ?: return
        if (!host.isAttachedToWindow || !host.isShown || !host.hasWindowFocus() ||
            host.windowVisibility != View.VISIBLE || host.scrollState != RecyclerView.SCROLL_STATE_IDLE) {
            stop()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now >= sampleAt) {
            val context = host.context
            val power = context.getSystemService(PowerManager::class.java)
            allowed = power.isInteractive && !MotionSpec.reduceMotion(context) &&
                !PowerSavePrefs.animationsPaused(context) && !ScenePower.constrained(context)
            sampleAt = now + 1500L
        }
        var visible = false
        val next = if (allowed && previous != 0L) elapsed + (now - previous).coerceIn(0, 200) else elapsed
        for (card in cards) {
            val shown = card.isShown && card.getLocalVisibleRect(rect)
            visible = visible || shown
            if (allowed && shown) card.advance(next) else card.pause()
        }
        previous = if (visible && allowed) now else 0L
        if (visible) elapsed = next
        val delay = GalleryRefresh.delay(visible, allowed)
        if (delay == null) {
            waitingForVisibility = true
            sampleAt = 0L
        } else {
            host.postDelayed(this, delay)
        }
    }
}

/** The bitmap contains only the keys, glass and candidates. The artwork uses the same FIT_CENTER transform. */
internal class GallerySceneView(context: Context, private val clock: GallerySceneClock) : AppCompatImageView(context) {
    private var scene: Drawable? = null
    private var finish: BackdropFinish? = null
    private var topFraction = 0f
    private var seconds = 0.0

    init { scaleType = ScaleType.FIT_CENTER }

    fun bindScene(background: Drawable, top: Float, style: KeycapStyle = KeycapStyle()) {
        clearScene()
        topFraction = top
        seconds = 0.0
        scene = background
        finish = BackdropFinish.forScene(style, background is CelestialBackdrop)
        background.setVisible(false, false)
        background.callback = this
        if (isAttachedToWindow) clock.attach(this)
        invalidate()
    }

    fun clearScene() {
        val old = scene ?: return
        clock.detach(this)
        old.callback = null
        unscheduleDrawable(old)
        scene = null
        finish = null
    }

    fun pause() {
        val background = scene ?: return
        if (background.isVisible) background.setVisible(false, false)
    }

    fun advance(elapsed: Long) {
        val background = scene ?: return
        if (!background.isVisible) background.setVisible(true, false)
        seconds = elapsed * .001
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (scene != null) clock.attach(this)
    }

    override fun onDetachedFromWindow() {
        if (scene != null) clock.detach(this)
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (scene != null) clock.refresh()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (scene != null) clock.refresh()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (scene != null) clock.refresh()
    }

    override fun verifyDrawable(who: Drawable): Boolean = who === scene || super.verifyDrawable(who)

    override fun invalidateDrawable(dr: Drawable) {
        if (dr === scene) invalidate() else super.invalidateDrawable(dr)
    }

    private val drawScene: (Canvas) -> Unit = { canvas ->
        when (val background = scene) {
            is CelestialBackdrop -> background.drawGallery(canvas, seconds)
            is GradientBackdrop -> background.drawGallery(canvas, seconds)
            is SceneryPhoto -> background.drawGallery(canvas, seconds)
            else -> background?.draw(canvas)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (scene != null) clock.resumeIfVisible()
        val background = scene
        val keys = drawable
        if (background != null && keys != null) {
            val saved = canvas.save()
            canvas.concat(imageMatrix)
            val bounds = keys.bounds
            val top = (bounds.height() * topFraction).roundToInt()
            val height = bounds.height() - top
            canvas.translate(0f, top.toFloat())
            background.setBounds(0, 0, bounds.width(), height)
            finish?.draw(canvas, bounds.width(), height, drawScene) ?: drawScene(canvas)
            canvas.restoreToCount(saved)
        }
        super.onDraw(canvas)
    }
}
