/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.SettingsPreferenceCorners
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/** Samples only the settings page's own backdrop; controls remain in the foreground. */
internal class SettingsBlurRoot private constructor(context: Context, content: View,
    private val list: RecyclerView?, private val scroll: ScrollView?, private val cards: ViewGroup?,
    private val singleCard: View?, cardRadiusDp: Float,
    private val compactPreferences: Boolean = false) : FrameLayout(context) {
    constructor(context: Context, content: View, list: RecyclerView, compact: Boolean,
        cardRadiusDp: Float = 20f) : this(context, content, list, null, null, null, cardRadiusDp, compact)

    constructor(context: Context, scroll: ScrollView, cards: ViewGroup, cardRadiusDp: Float) :
        this(context, scroll, null, scroll, cards, null, cardRadiusDp)

    constructor(context: Context, content: View, card: View, cardRadiusDp: Float) :
        this(context, content, null, null, null, card, cardRadiusDp)
    private val target = BlurTarget(context)
    private val backdrop = Backdrop(context)
    private val blur = CardBlurView(context)
    private val rootLocation = IntArray(2)
    private val childLocation = IntArray(2)
    private val cardPath = Path()
    private val viewportBounds = RectF()
    private val card = RectF()
    private val radius = cardRadiusDp * resources.displayMetrics.density
    private val settingsCorners = SettingsPreferenceCorners(resources.displayMetrics.density)
    private val preDraw = ViewTreeObserver.OnPreDrawListener { updateCardMask(); true }
    private var hostActive = false
    private var maskHash = 0

    init {
        target.isClickable = false
        target.addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        blur.isClickable = false
        blur.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(target, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(blur, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        content.background = null
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // Older versions use the existing non-blurred card and never initialize
        // the library's legacy RenderScript/OpenGL backends.
        blur.visibility = View.GONE
    }

    fun setBackdrop(drawable: Drawable, enabled: Boolean) {
        // BlurTarget records its children, so the backdrop must be a child view.
        backdrop.background = drawable
        setGlassEnabled(enabled && hostActive)
    }

    fun setHostActive(active: Boolean) {
        hostActive = active
        setGlassEnabled(active && ThemeManager.glassActive)
    }

    private var configured = false
    private var running = false

    private var pendingGlass = false
    private val startGlass = Runnable {
        if (pendingGlass && isAttachedToWindow && hostActive) {
            pendingGlass = false
            setGlassEnabled(ThemeManager.glassActive, afterDraw = true)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (pendingGlass) {
            removeCallbacks(startGlass)
            post(startGlass)
        }
    }

    private fun setGlassEnabled(enabled: Boolean, afterDraw: Boolean = false) {
        // Submit the first frame with the same glow and translucent cards before
        // allocating the full-window blur target. A stopped page must not restart it.
        if (!configured && !afterDraw && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pendingGlass = enabled
            backdrop.setGlowEnabled(enabled)
            if (!enabled) removeCallbacks(startGlass)
            return
        }
        if (running == enabled) return
        if (enabled && !configured && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            blur.setupWith(target).setBlurRadius(16f)
            configured = true
        }
        running = enabled
        backdrop.setGlowEnabled(enabled)
        blur.visibility = if (enabled) View.VISIBLE else View.GONE
        blur.setBlurEnabled(enabled)
        blur.setBlurAutoUpdate(enabled)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (running) blur.setBlurAutoUpdate(true)
        viewTreeObserver.addOnPreDrawListener(preDraw)
        setGlassEnabled(hostActive && ThemeManager.glassActive)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(startGlass)
        viewTreeObserver.removeOnPreDrawListener(preDraw)
        if (running) blur.setBlurAutoUpdate(false)
        super.onDetachedFromWindow()
    }

    private fun updateCardMask() {
        if (blur.visibility != View.VISIBLE) return
        singleCard?.let { child ->
            getLocationInWindow(rootLocation)
            child.getLocationInWindow(childLocation)
            val left = (childLocation[0] - rootLocation[0]).toFloat()
            val top = (childLocation[1] - rootLocation[1]).toFloat()
            card.set(left, top, left + child.width, top + child.height)
            val geometry = 31 * card.hashCode() + child.visibility
            if (geometry != maskHash) {
                maskHash = geometry
                cardPath.reset()
                if (child.visibility == View.VISIBLE) cardPath.addRoundRect(card, radius, radius, Path.Direction.CW)
                blur.setMask(cardPath)
            }
            return
        }
        val viewport = list ?: scroll ?: return
        backdrop.setScroll(list?.computeVerticalScrollOffset() ?: scroll?.scrollY ?: 0)
        getLocationInWindow(rootLocation)
        cardPath.rewind()
        var geometry = 1
        viewport.getLocationInWindow(childLocation)
        val clipLeft = (childLocation[0] - rootLocation[0]).toFloat()
        val clipTop = (childLocation[1] - rootLocation[1]).toFloat()
        viewportBounds.set(clipLeft, clipTop, clipLeft + viewport.width, clipTop + viewport.height)
        val cardParent = list ?: cards ?: return
        for (index in 0 until cardParent.childCount) {
            val child = cardParent.getChildAt(index)
            if (child.visibility != View.VISIBLE) continue
            val position = list?.getChildAdapterPosition(child) ?: RecyclerView.NO_POSITION
            if (list != null) {
                if (position < 0 || (list.adapter as? PreferenceGroupAdapter)?.getItem(position) is PreferenceCategory) continue
            } else if (child !is com.google.android.material.card.MaterialCardView) continue
            child.getLocationInWindow(childLocation)
            val left = (childLocation[0] - rootLocation[0]).toFloat()
            val top = (childLocation[1] - rootLocation[1]).toFloat()
            card.set(left, top, left + child.width, top + child.height)
            val edges = if (list != null && compactPreferences) settingsCorners.joinedEdges(
                list.adapter as? PreferenceGroupAdapter, position
            ) else 0
            if (list != null && compactPreferences) {
                val inset = resources.displayMetrics.density
                card.inset(inset, 0f)
                settingsCorners.addTo(cardPath, card, edges)
            } else cardPath.addRoundRect(card, radius, radius, Path.Direction.CW)
            geometry = 31 * geometry + card.hashCode() + edges
        }
        // A nested or inset-adjusted viewport can move without changing its
        // dimensions. Include its offset so a stale clip is never reused.
        geometry = 31 * geometry + clipLeft.toBits()
        geometry = 31 * geometry + clipTop.toBits()
        geometry = 31 * geometry + viewport.width
        geometry = 31 * geometry + viewport.height
        if (geometry != maskHash) {
            maskHash = geometry
            blur.setMask(cardPath, viewportBounds)
        }
    }

    private class CardBlurView(context: Context) : BlurView(context) {
        private val mask = Path()
        private val viewport = RectF()
        fun setMask(path: Path, bounds: RectF? = null) {
            mask.set(path)
            if (bounds == null) viewport.setEmpty() else viewport.set(bounds)
            invalidate()
        }
        override fun draw(canvas: Canvas) {
            val checkpoint = canvas.save()
            // Clip to the rectangular viewport directly. Path.op rebuilt an intersection on
            // every pre-draw, including when only a switch or ripple was animating.
            if (!viewport.isEmpty) canvas.clipRect(viewport)
            canvas.clipPath(mask)
            super.draw(canvas)
            canvas.restoreToCount(checkpoint)
        }
    }

    /** Subtle app-owned backdrop; moves with scrolling and is sampled by BlurTarget. */
    private class Backdrop(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val transform = Matrix()
        private var glow: RadialGradient? = null
        private var scroll = 0
        private var glowEnabled = false
        fun setGlowEnabled(enabled: Boolean) {
            if (glowEnabled == enabled) return
            glowEnabled = enabled
            invalidate()
        }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) { glow = null; return }
            val surface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.GRAY)
            val primary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, surface)
            // Avoid a dark halo on light themes. Interpolate the same hue to zero alpha.
            val accent = if (ColorUtils.calculateLuminance(primary) < ColorUtils.calculateLuminance(surface))
                Color.WHITE else primary
            glow = RadialGradient(w * .72f, h * .38f, maxOf(w, h) * .5f,
                ColorUtils.setAlphaComponent(accent, 12), ColorUtils.setAlphaComponent(accent, 0), Shader.TileMode.CLAMP)
        }
        fun setScroll(value: Int) {
            if (scroll == value) return
            scroll = value
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!glowEnabled) return
            glow?.let {
                transform.setTranslate(0f, -(scroll * .08f).coerceAtMost(height * .2f))
                it.setLocalMatrix(transform)
                paint.shader = it
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                paint.shader = null
            }
        }
    }
}
