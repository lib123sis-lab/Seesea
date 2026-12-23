// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.ImageView
import androidx.annotation.RequiresApi
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/** Only this image layer is blurred; candidate text, buttons and host windows are separate. */
internal class CandidateBarBackgroundView(context: Context, clippedByParent: Boolean = false) : ImageView(context) {
    internal var blurred = false
        private set

    init {
        scaleType = ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // Standalone images need their own outline. When embedded, use the
        // parent's single mask for the photo, blur and contrast wash together.
        if (!clippedByParent) {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = org.fcitx.fcitx5.android.design.DesignTokens.Radius.capsule * resources.displayMetrics.density
                setColor(android.graphics.Color.TRANSPARENT)
            }
            clipToOutline = true
        }
    }

    fun refreshBlur() {
        val enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && drawable != null &&
            ThemeManager.glassActive && isAttachedToWindow && isShown &&
            windowVisibility == View.VISIBLE && isHardwareAccelerated &&
            !org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs.blurPaused(context)
        if (blurred == enabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BlurApi31.apply(this, enabled)
        blurred = enabled
    }

    private val glassListener = ThemeManager.OnThemeChangeListener { refreshBlur() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ThemeManager.addOnChangedListener(glassListener)
        post { refreshBlur() }
    }
    override fun onVisibilityChanged(changedView: View, visibility: Int) { super.onVisibilityChanged(changedView, visibility); refreshBlur() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); refreshBlur() }
    override fun onDetachedFromWindow() {
        ThemeManager.removeOnChangedListener(glassListener)
        if (blurred && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BlurApi31.apply(this, false)
        blurred = false
        super.onDetachedFromWindow()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object BlurApi31 {
        fun apply(view: View, enabled: Boolean) {
            val radius = 8f * view.resources.displayMetrics.density
            view.setRenderEffect(if (enabled) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) else null)
        }
    }
}
