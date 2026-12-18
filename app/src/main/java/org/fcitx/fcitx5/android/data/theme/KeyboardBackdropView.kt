// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.drawable.Drawable
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.ImageView
import androidx.annotation.RequiresApi

/** Blurs only this image's own render node, never the keys or the host app. */
internal class KeyboardBackdropImage(context: Context) : ImageView(context) {
    // Each keyboard owns its session. Disposing an older InputView must not pause a new one.
    val typingBudget = SceneFramePolicy.TypingBudget()
    var sessionActive = ThemeManager.inputSessionActive
        set(value) {
            field = value
            if (!value) typingBudget.reset()
            syncSceneVisibility()
            refreshBlur()
            if (value) postInvalidateOnAnimation()
        }

    // The IME can finish a session without detaching the ImageView. Explicitly
    // stop decoding and scheduled frames instead of waiting for another draw.
    private fun syncSceneVisibility() {
        val scene = drawable
        if (scene !is SceneryPhoto && scene !is CelestialBackdrop && scene !is PhotoDrift) return
        val visible = sessionActive && isAttachedToWindow && isShown && windowVisibility == View.VISIBLE
        if (scene.isVisible != visible) scene.setVisible(visible, false)
    }

    override fun setImageDrawable(next: Drawable?) {
        val old = drawable
        if (old !== next && (old is SceneryPhoto || old is CelestialBackdrop || old is PhotoDrift)) {
            old.setVisible(false, false)
        }
        super.setImageDrawable(next)
        syncSceneVisibility()
    }

    private var blurApplied = false
    private val themeListener = ThemeManager.OnThemeChangeListener { refreshBlur() }
    var directInputActive = false
        set(value) {
            if (field == value) return
            field = value
            refreshBlur()
        }

    private fun refreshBlur() {
        if (!isAttachedToWindow) return
        val enabled = directInputActive && !ThemeManager.activeTheme.separateDeck &&
            KeyboardBackdropPolicy.active(Build.VERSION.SDK_INT, ThemeManager.glassActive,
            sessionActive, isAttachedToWindow, isShown,
            windowVisibility == View.VISIBLE, isHardwareAccelerated)
        if (enabled == blurApplied) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BackdropBlurApi31.set(this, enabled)
        blurApplied = enabled
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncSceneVisibility()
        ThemeManager.addOnChangedListener(themeListener)
        post { refreshBlur(); if (sessionActive) invalidate() }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncSceneVisibility()
        if (sessionActive && visibility == View.VISIBLE) postInvalidateOnAnimation()
        refreshBlur()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncSceneVisibility()
        if (sessionActive && visibility == View.VISIBLE) postInvalidateOnAnimation()
        refreshBlur()
    }

    override fun onDetachedFromWindow() {
        val scene = drawable
        if (scene is SceneryPhoto || scene is CelestialBackdrop || scene is PhotoDrift) scene.setVisible(false, false)
        ThemeManager.removeOnChangedListener(themeListener)
        if (blurApplied && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BackdropBlurApi31.set(this, false)
        blurApplied = false
        super.onDetachedFromWindow()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object BackdropBlurApi31 {
        fun set(view: ImageView, enabled: Boolean) {
            val radius = 10f * view.resources.displayMetrics.density
            view.setRenderEffect(if (enabled) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) else null)
        }
    }
}
