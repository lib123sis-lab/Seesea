// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.widget.ImageView

/** Owns the active artwork and its frame callbacks, including visibility across input sessions. */
internal class KeyboardBackdropImage(context: Context) : ImageView(context) {
    // Each keyboard owns its session. Disposing an older InputView must not pause a new one.
    val typingBudget = SceneFramePolicy.TypingBudget()
    var sessionActive = ThemeManager.inputSessionActive
        set(value) {
            if (field == value) return
            field = value
            if (!value) typingBudget.reset()
            syncSceneVisibility()
            refreshFinish()
            if (value) postInvalidateOnAnimation()
        }

    // The IME can finish a session without detaching the ImageView. Explicitly
    // stop decoding and scheduled frames instead of waiting for another draw.
    private fun currentScene(): Drawable? = when (val scene = drawable) {
        is SceneryPhoto, is CelestialBackdrop, is PhotoDrift -> scene
        else -> null
    }

    private var aggregatedVisible = true
    private fun syncSceneVisibility() {
        val scene = currentScene() ?: return
        val visible = sessionActive && aggregatedVisible && isAttachedToWindow && isShown && windowVisibility == View.VISIBLE
        if (scene.isVisible != visible) scene.setVisible(visible, false)
    }

    override fun setImageDrawable(next: Drawable?) {
        if (drawable !== next) currentScene()?.setVisible(false, false)
        super.setImageDrawable(next)
        syncSceneVisibility()
    }

    var finish: BackdropFinish? = null
        set(value) {
            if (field === value) return
            field = value
            refreshFinish(force = true)
            invalidate()
        }
    var videoLayer: View? = null
        set(value) {
            if (field === value) return
            field = value
            refreshFinish(force = true)
        }
    private var finishApplied = false
    var directInputActive = false
        set(value) {
            if (field == value) return
            field = value
            refreshFinish()
        }

    private fun refreshFinish(force: Boolean = false) {
        if (Build.VERSION.SDK_INT < 31 || !isAttachedToWindow) return
        val enabled = directInputActive && aggregatedVisible && KeyboardBackdropPolicy.active(
            Build.VERSION.SDK_INT, finish != null, sessionActive, isAttachedToWindow, isShown,
            windowVisibility == View.VISIBLE, isHardwareAccelerated)
        if (!force && enabled == finishApplied) return
        finish?.install(this, enabled) ?: setRenderEffect(null)
        videoLayer?.let { layer -> finish?.install(layer, enabled) ?: layer.setRenderEffect(null) }
        finishApplied = enabled
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncSceneVisibility()
        refreshFinish()
        post { refreshFinish(); if (sessionActive) invalidate() }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncSceneVisibility()
        if (sessionActive && visibility == View.VISIBLE) postInvalidateOnAnimation()
        refreshFinish()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        aggregatedVisible = isVisible
        syncSceneVisibility()
        refreshFinish()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncSceneVisibility()
        if (sessionActive && visibility == View.VISIBLE) postInvalidateOnAnimation()
        refreshFinish()
    }

    override fun onDetachedFromWindow() {
        currentScene()?.setVisible(false, false)
        if (finishApplied && Build.VERSION.SDK_INT >= 31) {
            setRenderEffect(null)
            videoLayer?.setRenderEffect(null)
        }
        finishApplied = false
        super.onDetachedFromWindow()
    }
}
