/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.content.Context
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.data.theme.KeyboardBackdropView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.status.StatusAreaWindow
import org.fcitx.fcitx5.android.input.toolbar.LiftBar
import org.fcitx.fcitx5.android.input.calculator.CalculatorWindow
import org.fcitx.fcitx5.android.input.translation.DraftViewport
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent

/**
 * Owns the constraints of the shared keyboard surface. The IME chooses a viewport and handles
 * gestures. This class only creates child views and applies geometry, with no preference writes.
 */
internal class KeyboardDeck(
    private val host: InputView,
    themedContext: Context,
    private val customBackground: KeyboardBackdropView,
    private val kawaiiBar: KawaiiBarComponent,
    private val windowManager: InputWindowManager,
    private val preedit: PreeditComponent,
    private val keyboardHeightDragHandle: KeyboardHeightDragHandle,
    private val bottomPaddingSpace: LiftBar,
    private val startupMonitor: StartupFrameMonitor
) {
    private val startupFrameProbe get() = startupMonitor.startupFrameProbe
    private val keyboardView get() = host.keyboardView
    private lateinit var floatingDragHandle: View

    // Give each padding view a separate touch target for simultaneous key and padding presses.
    private val leftPaddingSpace = host.view(::View) { isClickable = true }
    private val rightPaddingSpace = host.view(::View) { isClickable = true }

    val translationSlot = android.widget.FrameLayout(themedContext).apply {
        id = View.generateViewId()
        visibility = View.GONE
    }

    val translationRail = android.widget.FrameLayout(themedContext).apply {
        id = View.generateViewId()
        visibility = View.GONE
        elevation = host.dp(2).toFloat()
    }

    // Do not resolve the window or toolbar views until the input scope is attached.
    fun create(handle: View): View {
        floatingDragHandle = handle
        return host.constraintLayout {
            // allow MotionEvent to be delivered to keyboard while pressing on padding views.
            // although it should be default for apps targeting Honeycomb (3.0, API 11) and higher,
            // but it's not the case on some devices ... just set it here
            isMotionEventSplittingEnabled = true
            add(customBackground, lParams(0, 0) {
                topOfParent()
                bottomOfParent()
                startOfParent()
                endOfParent()
            })
            add(floatingDragHandle, lParams(host.dp(64),host.dp(48)) {
                bottomOfParent()
                centerHorizontally()
            })
            // The translation pill and strip share a host, with independent glass surfaces.
            kawaiiBar.view.addView(translationSlot, android.widget.FrameLayout.LayoutParams(matchParent, wrapContent))
            kawaiiBar.view.addView(translationRail, android.widget.FrameLayout.LayoutParams(
                host.dp(KawaiiBarComponent.LANGUAGE_WIDTH), matchParent, android.view.Gravity.START))
            add(kawaiiBar.view, lParams(matchParent, host.dp(KawaiiBarComponent.HEIGHT)) {
                topOfParent()
                centerHorizontally()
            })
            // v5.1 A2 / M-39: keep the grab band 20dp inside the window edges; the side strips
            // stay free for the system back gesture and are not part of the drag hit area.
            add(keyboardHeightDragHandle, lParams(0, host.dp(KeyboardHeightDragPolicy.TOUCH_HEIGHT_DP)) {
                below(kawaiiBar.view)
                startOfParent()
                endOfParent()
                marginStart = host.dp(KeyboardHeightDragHandle.EDGE_GUARD_DP)
                marginEnd = host.dp(KeyboardHeightDragHandle.EDGE_GUARD_DP)
            })
            add(leftPaddingSpace, lParams {
                below(kawaiiBar.view)
                startOfParent()
                above(floatingDragHandle)
            })
            add(rightPaddingSpace, lParams {
                below(kawaiiBar.view)
                endOfParent()
                above(floatingDragHandle)
            })
            add(windowManager.view, lParams {
                below(keyboardHeightDragHandle)
                above(bottomPaddingSpace)
            })
            add(bottomPaddingSpace, lParams {
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
                above(floatingDragHandle)
            })
        }
    }

    fun applyTheme(palette: Theme) {
        if (ThemeManager.glassActive && translationSlot.visibility == VISIBLE)
            translationSlot.background = pillBackground(palette)
    }

    private fun layoutTranslationPill(detached: Boolean, panelHeight: Int) {
        val inset = if (detached) host.dp(8) else 0
        val slot = translationSlot.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        val rail = translationRail.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        val slotHeight = if (detached) panelHeight else ViewGroup.LayoutParams.WRAP_CONTENT
        val railHeight = if (detached) panelHeight else ViewGroup.LayoutParams.MATCH_PARENT
        if (slot.height != slotHeight || slot.marginStart != inset) {
            slot.height = slotHeight
            slot.marginStart = inset
            slot.marginEnd = inset
            translationSlot.layoutParams = slot
        }
        if (rail.height != railHeight || rail.marginStart != inset) {
            rail.height = railHeight
            rail.marginStart = inset
            translationRail.layoutParams = rail
        }
        val radius = if (detached) host.dp(26f) else 0f
        roundSurface(translationSlot, radius)
        translationSlot.elevation = if (detached) host.dp(3f) else 0f
        translationRail.elevation = translationSlot.elevation + host.dp(2f)
        if (!detached) translationSlot.background = null
        else if (translationSlot.background == null) {
            translationSlot.background = pillBackground(host.theme)
        }
    }

    private fun pillBackground(palette: Theme): android.graphics.drawable.Drawable {
        val radius = host.dp(26f)
        val base = palette.barColor
        fun tintAt(alpha: Int) = androidx.core.graphics.ColorUtils.setAlphaComponent(base, alpha)
        val tint = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(tintAt(202), tintAt(if (palette.isDark) 176 else 158), tintAt(194))
        ).apply {
            cornerRadius = radius
            setStroke(host.dp(1), if (palette.isDark) 0x6099bada else 0x66ffffff)
        }
        return palette.glassKeySurface(tint, radius, host.dp(1))
    }

    private class SurfaceOutline(val radius: Float) : android.view.ViewOutlineProvider() {
        override fun getOutline(view: View, outline: android.graphics.Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private fun roundSurface(view: View, radius: Float) {
        val rounded = radius > 0f
        if (view.clipToOutline != rounded) view.clipToOutline = rounded
        // Android already rebuilds the outline on size changes.
        if (rounded && (view.outlineProvider as? SurfaceOutline)?.radius != radius) {
            view.outlineProvider = SurfaceOutline(radius)
        }
    }

    fun layoutSurfaces(glass: Boolean, floating: Boolean, panel: View?): Int {
        val backgroundTopToTop = if (glass) LayoutParams.PARENT_ID else LayoutParams.UNSET
        // The grab strip is transparent on every non-glass theme, including solid colors.
        val backgroundTopToBottom = if (glass) LayoutParams.UNSET else keyboardHeightDragHandle.id
        val detached = glass && panel != null
        // The three language actions share the pill. Keep the candidate strip on the deck.
        val gap = host.dp(8)
        val backgroundTopMargin = DraftViewport.deckOffset(glass, panel?.minimumHeight, host.dp(84), gap)
        val panelHeight = if (detached) backgroundTopMargin - gap else panel?.minimumHeight ?: 0
        layoutTranslationPill(detached, panelHeight)
        val separateHandle = floating && !glass
        val backgroundBottomToBottom = if (separateHandle) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val backgroundBottomToTop = if (separateHandle) floatingDragHandle.id else LayoutParams.UNSET
        val backgroundParams = customBackground.layoutParams as LayoutParams
        val sameBackground = backgroundParams.topToTop == backgroundTopToTop &&
            backgroundParams.topToBottom == backgroundTopToBottom && backgroundParams.topMargin == backgroundTopMargin &&
            backgroundParams.bottomToBottom == backgroundBottomToBottom && backgroundParams.bottomToTop == backgroundBottomToTop
        startupFrameProbe?.let { probe ->
            val bucket = probe.bucket()
            probe.sizeCalls[bucket]++
            if (sameBackground) probe.backgroundSame[bucket]++
        }
        floatingDragHandle.visibility = if (floating) VISIBLE else GONE
        roundSurface(keyboardView, if (glass) host.dp(22f) else 0f)
        if (!sameBackground) {
            backgroundParams.topToTop = backgroundTopToTop
            backgroundParams.topToBottom = backgroundTopToBottom
            backgroundParams.topMargin = backgroundTopMargin
            backgroundParams.bottomToBottom = backgroundBottomToBottom
            backgroundParams.bottomToTop = backgroundBottomToTop
            customBackground.layoutParams = backgroundParams
        }
        roundSurface(customBackground, when { detached -> host.dp(22f); glass -> 0f; floating -> host.dp(20f); else -> host.dp(16f) })
        roundSurface(windowManager.view, if (separateHandle) host.dp(20).toFloat() else 0f)
        val barHeight = host.dp(KawaiiBarComponent.HEIGHT) + if (detached) backgroundTopMargin else panelHeight
        roundSurface(kawaiiBar.view, when {
            glass -> 0f
            panel != null -> minOf(host.dp(44f), barHeight / 2f)
            else -> host.dp(DesignTokens.Radius.capsule.toFloat())
        })
        return barHeight
    }

    fun layoutWidths(targetWidth: Int, floating: Boolean, inlinePanel: Boolean, barHeight: Int): LayoutParams? {
        val keyboardParams = keyboardView.layoutParams as? LayoutParams
        if (keyboardParams != null && (keyboardParams.width != targetWidth ||
                (!floating && keyboardParams.height != ViewGroup.LayoutParams.WRAP_CONTENT))) {
            keyboardParams.width = targetWidth
            if (!floating) keyboardParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            keyboardView.layoutParams = keyboardParams
        }
        val inset = if (inlinePanel) host.dp(6) else 0
        val barWidth = if (!inlinePanel) targetWidth
            else if (targetWidth > 0) (targetWidth - inset * 2).coerceAtLeast(1) else 0
        val barParams = kawaiiBar.view.layoutParams as? LayoutParams
        if (barParams != null && (barParams.width != barWidth || barParams.height != barHeight ||
                barParams.marginStart != inset)) {
            barParams.width = barWidth
            barParams.height = barHeight
            barParams.marginStart = inset
            barParams.marginEnd = inset
            kawaiiBar.view.layoutParams = barParams
        }
        if (preedit.ui.root.layoutParams != null && preedit.ui.root.layoutParams.width != targetWidth)
            preedit.ui.root.updateLayoutParams<LayoutParams> { width = targetWidth }
        return keyboardParams
    }

    fun layoutStrip(glass: Boolean, floating: Boolean, hideTop: Boolean): Int {
        // GONE removes pixels, touch targets and occupied height; height=0 means MATCH_CONSTRAINT here.
        // The gone anchor retains its top constraint so existing below(...) constraints stay stable.
        kawaiiBar.view.visibility = if (hideTop) View.GONE else View.VISIBLE
        kawaiiBar.view.importantForAccessibility = if (hideTop) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        // G26: no bar means no grab strip; the floating tablet panel keeps its own resize handle.
        keyboardHeightDragHandle.visibility =
            if (kawaiiBar.view.visibility == View.VISIBLE && !floating) View.VISIBLE
            else View.GONE
        val touchHeight = host.dp(KeyboardHeightDragPolicy.TOUCH_HEIGHT_DP)
        val stripHeight = KeyboardHeightDragPolicy.stripHeightPx(glass, touchHeight)
        val stripWidth = if (glass) host.dp(KeyboardHeightDragPolicy.GLASS_TARGET_WIDTH_DP) else 0
        keyboardHeightDragHandle.apply {
            if (layoutParams.width != stripWidth) updateLayoutParams { width = stripWidth }
            translationY = KeyboardHeightDragPolicy.stripTopPx(glass, touchHeight).toFloat()
            translationZ = if (glass) host.dp(1).toFloat() else 0f
        }
        // The candidate row must stay above the keys: in the floating panel the bar and the keys
        // are separate surfaces and a row added later would otherwise paint over the candidates.
        if (kawaiiBar.view.visibility == View.VISIBLE) {
            val barParent = kawaiiBar.view.parent as? android.view.ViewGroup
            if (barParent != null && barParent.indexOfChild(kawaiiBar.view) != barParent.childCount - 1)
                barParent.bringChildToFront(kawaiiBar.view)
        }
        return stripHeight
    }

    fun layoutLift(paddingHeight: Int, paddingBottom: Int) {
        val paddingParams = bottomPaddingSpace.layoutParams as LayoutParams
        if (paddingParams.height == paddingHeight && paddingParams.bottomMargin == paddingBottom) {
            startupFrameProbe?.let { it.paddingSame[it.bucket()]++ }
        } else {
            paddingParams.height = paddingHeight
            paddingParams.bottomMargin = paddingBottom
            bottomPaddingSpace.layoutParams = paddingParams
        }
    }

    fun layoutPanel(
        active: InputWindow?, sidePadding: Int, glass: Boolean, floating: Boolean,
        fillLift: Boolean, heights: KeyboardDeckSizing.Heights, paddingBottom: Int, floatingSafeBottom: Int
    ) {
        val hasSidePadding = sidePadding != 0
        val paddingVisibility = if (hasSidePadding) VISIBLE else GONE
        leftPaddingSpace.visibility = paddingVisibility
        rightPaddingSpace.visibility = paddingVisibility
        if (hasSidePadding) {
            if (leftPaddingSpace.layoutParams.width != sidePadding)
                leftPaddingSpace.updateLayoutParams { width = sidePadding }
            if (rightPaddingSpace.layoutParams.width != sidePadding)
                rightPaddingSpace.updateLayoutParams { width = sidePadding }
        }
        val windowParams = windowManager.view.layoutParams as LayoutParams
        val parentEdge = if (hasSidePadding) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val startToEnd = if (hasSidePadding) leftPaddingSpace.id else LayoutParams.UNSET
        val endToStart = if (hasSidePadding) rightPaddingSpace.id else LayoutParams.UNSET
        // A docked window without side padding already spans the parent width.
        // MATCH_PARENT avoids a second ConstraintLayout measurement of the key tree.
        val windowWidth = if (!floating && !hasSidePadding)
            ViewGroup.LayoutParams.MATCH_PARENT else LayoutParams.MATCH_CONSTRAINT
        // Carry the panel surface behind the navigation inset. Only the controls need
        // safe padding. The extra search grip clearance belongs to the main keyboard.
        val coverBottom = fillLift && (active is HandwritingWindow ||
            active is StatusAreaWindow || active is CalculatorWindow)
        val safeBottom = if (coverBottom) floatingSafeBottom.coerceIn(0, paddingBottom) else 0
        when (active) {
            is HandwritingWindow -> active.setSafeBottom(safeBottom)
            is StatusAreaWindow -> active.setSafeBottom(safeBottom)
            is CalculatorWindow -> active.setSafeBottom(safeBottom)
            else -> Unit
        }
        val outerBottom = if (coverBottom) 0 else paddingBottom
        val windowHeight = KeyboardViewportSizing.panelHeightPx(heights.panel, heights.lift, fillLift) +
            (paddingBottom - outerBottom)
        val windowTop = if (glass) kawaiiBar.view.id else keyboardHeightDragHandle.id
        if (windowParams.width != windowWidth || windowParams.height != windowHeight ||
            windowParams.topToBottom != windowTop ||
            windowParams.goneBottomMargin != outerBottom ||
            windowParams.startToStart != parentEdge ||
            windowParams.endToEnd != parentEdge || windowParams.startToEnd != startToEnd ||
            windowParams.endToStart != endToStart) {
            windowParams.width = windowWidth
            windowParams.topToBottom = windowTop
            windowParams.height = windowHeight
            windowParams.goneBottomMargin = outerBottom
            windowParams.startToStart = parentEdge
            windowParams.endToEnd = parentEdge
            windowParams.startToEnd = startToEnd
            windowParams.endToStart = endToStart
            windowManager.view.layoutParams = windowParams
        }
    }

    fun layoutPreedit(sidePadding: Int, glass: Boolean, hasPanel: Boolean, barHeight: Int, insideKeyboard: Boolean) {
        // Start on the straight top edge of the rounded strip. Keep the popup hit area
        // aligned by padding its container instead of translating the visible text.
        val cornerInset = when {
            insideKeyboard -> 0
            glass -> host.dp(22)
            hasPanel -> minOf(host.dp(44), barHeight / 2)
            else -> host.dp(DesignTokens.Radius.capsule)
        }
        val previewInset = maxOf(sidePadding, cornerInset)
        preedit.ui.root.setPadding(previewInset, 0, previewInset, 0)
        val barPadding = if (!hasPanel) sidePadding else 0
        kawaiiBar.view.setPadding(barPadding, 0, barPadding, 0)
    }
}
