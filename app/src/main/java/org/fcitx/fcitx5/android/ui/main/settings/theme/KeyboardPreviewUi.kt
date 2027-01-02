/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.barWash
import org.fcitx.fcitx5.android.data.theme.importedLayout
import org.fcitx.fcitx5.android.data.theme.SkinBitmaps
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.data.theme.KeyboardBackdropView
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.input.keyboard.KeyboardSizing
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.data.theme.keyboardBackdrop
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.input.keyboard.keyboardDensity
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalMargin
import splitties.views.dsl.core.lParams

class KeyboardPreviewUi(override val ctx: Context, val theme: Theme, initialBackdrop: Drawable? = null) : Ui {

    var intrinsicWidth: Int = -1
        private set

    var intrinsicHeight: Int = -1
        private set

    private val navbarBackground = ThemeManager.prefs.navbarBackground
    private val keyBorder by ThemeManager.prefs.keyBorder
    // Explicit types: inferring these from ThemeManager.prefs trips Kotlin's recursive-type
    // checker because the prefs registry references UI classes in this package.
    private val keyBorderPref: ManagedPreference<Boolean> = ThemeManager.prefs.keyBorder
    private val keyRadiusPref: ManagedPreference<Int> = ThemeManager.prefs.keyRadius
    private val keyRippleEffectPref: ManagedPreference<Boolean> = ThemeManager.prefs.keyRippleEffect

    private val navbarBkgChangeListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        recalculateSize()
    }

    /**
     * F3: key geometry and colors are edited right above this preview. Rebuilding the fake
     * keyboard on every relevant preference change keeps what the user sees in sync with the
     * values that will be applied to the real keyboard after leaving the editor.
     */
    private val livePreviewListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        if (previewAttached) {
            val draft = backdropDraft
            setTheme(currentTheme, currentBackground)
            draft?.let { previewKeycaps(it) }
        }
    }

    private var currentTheme: Theme = theme
    private lateinit var palette: Theme.Runtime
    private var previewGlass = ThemeManager.glassFor(KeycapStyle.read(ctx, theme.name))
    private var currentBackground: Drawable? = null
    // Reuse the decoded photo while dragging sliders. Each frame gets its own mutable filter.
    private var previewPhoto: Drawable.ConstantState? = null
    private var previewAttached = false

    private val bkg = KeyboardBackdropView(ctx, preview = true)

    internal companion object {
        private fun stripHeightPx(ctx: Context, glass: Boolean) =
            KeyboardHeightDragPolicy.stripHeightPx(glass, ctx.dp(KeyboardHeightDragPolicy.TOUCH_HEIGHT_DP))

        fun backdropTopPx(ctx: Context, glass: Boolean = ThemeManager.glassActive): Int =
            if (glass) 0 else ctx.dp(KawaiiBarComponent.HEIGHT) + stripHeightPx(ctx, glass)

        fun heightPx(ctx: Context, size: KeyboardViewportSizing.Size, glass: Boolean = ThemeManager.glassActive): Int =
            ctx.dp(KawaiiBarComponent.HEIGHT) + stripHeightPx(ctx, glass) + size.keyboardHeightPx +
                size.bottomPaddingPx.coerceIn(ctx.dp(4), ctx.dp(12))
    }

    private val barHeight = ctx.dp(KawaiiBarComponent.HEIGHT)
    private val stripHeight get() = stripHeightPx(ctx, previewGlass)
    private val fakeKawaiiBar = FrameLayout(ctx).apply { id = View.generateViewId() }

    private var keyboardSize = KeyboardSizing.preview(ctx)
    private lateinit var fakeKeyboardWindow: TextKeyboard

    private val fakeInputView = constraintLayout {
        add(bkg, lParams {
            centerInParent()
        })
        add(fakeKawaiiBar, lParams(height = barHeight) {
            centerHorizontally()
        })
    }

    override val root = object : FrameLayout(ctx) {
        init {
            add(fakeInputView, lParams())
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            previewAttached = true
            recalculateSize()
            onSizeMeasured?.invoke(intrinsicWidth, intrinsicHeight)
            navbarBackground.registerOnChangeListener(navbarBkgChangeListener)
            keyBorderPref.registerOnChangeListener(livePreviewListener)
            keyRadiusPref.registerOnChangeListener(livePreviewListener)
            keyRippleEffectPref.registerOnChangeListener(livePreviewListener)
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            recalculateSize()
        }

        override fun onDetachedFromWindow() {
            previewAttached = false
            navbarBackground.unregisterOnChangeListener(navbarBkgChangeListener)
            keyBorderPref.unregisterOnChangeListener(livePreviewListener)
            keyRadiusPref.unregisterOnChangeListener(livePreviewListener)
            keyRippleEffectPref.unregisterOnChangeListener(livePreviewListener)
            super.onDetachedFromWindow()
        }
    }

    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    init {
        setTheme(theme, initialBackdrop)
    }

    fun recalculateSize() {
        keyboardSize = KeyboardSizing.preview(ctx)
        fakeKeyboardWindow.applyDensity(ctx.keyboardDensity())
        fakeKeyboardWindow.updateLayoutParams<ConstraintLayout.LayoutParams> {
            height = keyboardSize.keyboardHeightPx
            horizontalMargin = keyboardSize.sidePaddingPx
            topMargin = stripHeight
        }
        intrinsicWidth = ctx.resources.displayMetrics.widthPixels
        // This card has no system navigation area. Limit only its decorative bottom band.
        intrinsicHeight = heightPx(ctx, keyboardSize, previewGlass)
        fakeInputView.updateLayoutParams<FrameLayout.LayoutParams> {
            width = intrinsicWidth
            height = intrinsicHeight
        }
    }

    private var backdropDraft: KeycapStyle? = null

    /** A trim changes the decoder range, not the layout or the key views. */
    internal fun previewVideo(theme: Theme.Custom, style: KeycapStyle) {
        currentTheme = theme
        backdropDraft = null
        previewKeycaps(style)
    }

    internal fun previewKeycaps(style: KeycapStyle) {
        val old = backdropDraft
        val glass = ThemeManager.glassFor(style)
        val colorChanged = palette.accent?.color != style.primaryColor
        if (glass != previewGlass) {
            previewGlass = glass
            applyBarAppearance(palette)
            recalculateSize()
            onSizeMeasured?.invoke(intrinsicWidth, intrinsicHeight)
        }
        fun applyTo(view: android.view.View) {
            if (view is org.fcitx.fcitx5.android.input.keyboard.KeyView) view.previewKeycaps(style)
            else if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) applyTo(view.getChildAt(index))
            }
        }
        applyTo(fakeKeyboardWindow)
        palette.update(currentTheme, style.primaryColor)
        if (colorChanged) paintBar(palette)
        if (colorChanged || old == null || old.glass != style.glass || old.brightness != style.brightness ||
            old.tone != style.tone) {
            bkg.applyGlassOverlay(palette, style)
        }
        if (currentBackground == null || currentTheme is Theme.Custom) {
            // Keep an active clip and its decoder when only key appearance changes.
            val previous = backdropDraft
            backdropDraft = style
            // Built-in scenes are dimmed by the host view. Keep their animation and decoded artwork.
            val photo = (currentTheme as? Theme.Custom)?.backgroundImage
            if (previous != null && (photo == null || previous.brightness == style.brightness) &&
                previous.photoBlur == style.photoBlur && previous.photoMotion == style.photoMotion &&
                previous.waterMotion == style.waterMotion &&
                previous.celestialMotion == style.celestialMotion) {
                if (previous.tone == style.tone || bkg.drawable is org.fcitx.fcitx5.android.data.theme.CelestialBackdrop) return
                val scene = bkg.drawable as? SceneryPhoto
                if (scene != null && currentTheme !is Theme.Custom) {
                    scene.tone = style.tone
                    return
                }
            }
            val source = currentBackground?.constantState ?: previewPhoto
            setBackground(currentTheme.keyboardBackdrop(ctx, keyBorder, style, source?.newDrawable(ctx.resources), allowMotion = true))
        }
    }

    fun setBackground(drawable: Drawable) {
        bkg.imageDrawable = drawable
    }

    private fun applyBarAppearance(theme: Theme) {
        bkg.updateLayoutParams<ConstraintLayout.LayoutParams> {
            topMargin = backdropTopPx(ctx, previewGlass)
        }
        paintBar(theme)
    }

    private fun paintBar(theme: Theme) {
        val art = theme.importedLayout()?.bar?.let(SkinBitmaps::decode)
        val wash = if (previewGlass) android.graphics.Color.TRANSPARENT else theme.barWash(1f, glass = false)
        val base = if (previewGlass) android.graphics.Color.TRANSPARENT else theme.barColor
        fakeKawaiiBar.background = if (art == null) {
            ColorDrawable(androidx.core.graphics.ColorUtils.compositeColors(wash, base))
        } else {
            // Match BarBackdrop's order, including transparent pixels in the imported strip.
            LayerDrawable(arrayOf(ColorDrawable(base), BitmapDrawable(ctx.resources, art), ColorDrawable(wash)))
        }
    }

    fun setTheme(theme: Theme, background: Drawable? = null) {
        backdropDraft = null
        currentTheme = theme
        currentBackground = background
        val style = KeycapStyle.read(ctx, theme.name)
        palette = Theme.Runtime(theme).apply { update(theme, style.primaryColor) }
        previewGlass = ThemeManager.glassFor(style)
        applyBarAppearance(palette)
        val photo = if (background == null && theme is Theme.Custom) theme.backgroundImage?.toDrawable() else null
        previewPhoto = photo?.constantState
        bkg.renderBackdrop(palette, keyBorder, style, photo, artwork = background)
        if (this::fakeKeyboardWindow.isInitialized) {
            fakeInputView.removeView(fakeKeyboardWindow)
        }
        fakeKawaiiBar.removeAllViews()
        val examples = ctx.getString(R.string.theme_color_preview_candidates).split(' ').filter { it.isNotBlank() }
        fakeKawaiiBar.addView(candidatePreviewRow(ctx, palette, examples), -1, -1)
        fakeKeyboardWindow = TextKeyboard(ctx, palette).also {
            it.onAttach()
            it.applyDensity(ctx.keyboardDensity())
            it.showPendingPinyin()
        }
        fakeInputView.apply {
            add(fakeKeyboardWindow, lParams(matchConstraints, keyboardSize.keyboardHeightPx) {
                below(fakeKawaiiBar)
                topMargin = stripHeight
                centerHorizontally(keyboardSize.sidePaddingPx)
            })
        }
    }
}
