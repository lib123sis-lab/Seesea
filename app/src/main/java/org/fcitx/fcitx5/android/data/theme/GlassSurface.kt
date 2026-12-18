// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*
import android.graphics.drawable.Drawable
import android.animation.ValueAnimator
import android.os.Build
import android.view.View

/** Frosted surface with a short, low-cost highlight on entry and theme changes. */
object GlassSurface {
    fun bind(view: View, theme: Theme, directInput: Boolean = false) {
        if (view.getTag(org.fcitx.fcitx5.android.R.id.glass_surface_binding) == true) return
        view.setTag(org.fcitx.fcitx5.android.R.id.glass_surface_binding, true)
        var animation: ValueAnimator? = null
        fun stopAnimation() {
            animation?.cancel()
            animation = null
        }
        fun refresh(updated: Theme) {
            stopAnimation()
            // The deck already has its final colour or user photo. Keep candidate surfaces separate.
            if (directInput && updated.separateDeck) {
                view.background = null
                return
            }
            val backdropAvailable = KeyboardBackdropPolicy.active(Build.VERSION.SDK_INT, ThemeManager.glassActive,
                ThemeManager.inputSessionActive, view.isAttachedToWindow, view.isShown,
                view.windowVisibility == View.VISIBLE, view.isHardwareAccelerated)
            val keySurfacesOpaque = KeyboardBackdropPolicy.surfaceAlpha(directInput && backdropAvailable,
                ThemeManager.prefs.keyBorder.getValue() || ThemeManager.isCharacter(updated),
                Color.alpha(updated.keyBackgroundColor), Color.alpha(updated.altKeyBackgroundColor),
                Color.alpha(updated.accentKeyBackgroundColor))
            val surface = Surface(updated, ThemeManager.glassActive, view.resources.displayMetrics.density, keySurfacesOpaque)
            view.background = surface
            view.post {
                fun canAnimate() = GlassPolicy.motionActive(
                    ThemeManager.glassActive,
                    Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled(),
                    view.isAttachedToWindow && view.isShown && view.windowVisibility == View.VISIBLE
                )
                if (view.background !== surface || !canAnimate()) return@post
                val motion = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1000L
                    addUpdateListener {
                        if (!canAnimate() || view.background !== surface) {
                            it.cancel()
                        } else {
                            surface.setHighlightPhase(it.animatedValue as Float)
                        }
                    }
                }
                animation = motion
                motion.start()
            }
        }
        val listener = ThemeManager.OnThemeChangeListener { refresh(it) }
        refresh(theme)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                ThemeManager.addOnChangedListener(listener)
                listener.onThemeChange(ThemeManager.activeTheme)
            }
            override fun onViewDetachedFromWindow(v: View) {
                stopAnimation()
                ThemeManager.removeOnChangedListener(listener)
            }
        })
        if (view.isAttachedToWindow) ThemeManager.addOnChangedListener(listener)
    }
    private class Surface(val theme: Theme, val glass: Boolean, density: Float, private val glassAlpha: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val area = RectF()
        private val radius = 16f * density
        private var highlight: Shader? = null
        private var movingHighlight: Shader? = null
        private val lightMatrix = Matrix()
        private var highlightPhase = 1f
        fun setHighlightPhase(phase: Float) {
            highlightPhase = phase
            invalidateSelf()
        }
        override fun onBoundsChange(bounds: Rect) {
            area.set(bounds)
            highlight = if (glass && bounds.height() > 0) LinearGradient(0f, area.top, 0f, area.bottom,
                if (theme.isDark) 0x16ffffff else 0x46ffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP) else null
            val band = area.width() * 0.25f
            movingHighlight = if (glass && band > 0f) LinearGradient(-band, 0f, band, 0f,
                intArrayOf(Color.TRANSPARENT, if (theme.isDark) 0x20ffffff else 0x32ffffff,
                    Color.TRANSPARENT), null, Shader.TileMode.CLAMP) else null
        }
        override fun draw(canvas: Canvas) {
            paint.shader = null; paint.style = Paint.Style.FILL
            paint.color = (theme.barColor and 0x00ffffff) or ((if (glass) glassAlpha else 255) shl 24)
            canvas.drawRoundRect(area, if (glass) radius else 0f, if (glass) radius else 0f, paint)
            if (glass) {
                paint.shader = highlight; canvas.drawRoundRect(area, radius, radius, paint); paint.shader = null
                movingHighlight?.let { light ->
                    val band = area.width() * 0.25f
                    lightMatrix.setTranslate(area.left - band + highlightPhase * (area.width() + 2f * band), 0f)
                    light.setLocalMatrix(lightMatrix)
                    paint.shader = light
                    canvas.drawRoundRect(area, radius, radius, paint)
                    paint.shader = null
                }
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 1f
                paint.color = if (theme.isDark) 0x32ffffff else 0x82ffffff.toInt()
                canvas.drawRoundRect(area, radius, radius, paint)
            }
        }
        override fun setAlpha(alpha: Int) { }
        override fun setColorFilter(filter: ColorFilter?) { }
        @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
