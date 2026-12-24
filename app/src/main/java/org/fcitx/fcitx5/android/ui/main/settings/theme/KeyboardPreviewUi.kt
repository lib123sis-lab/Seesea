/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.data.theme.barWash
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.data.theme.KeyboardBackdropView
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragHandle
import org.fcitx.fcitx5.android.data.theme.keyboardBackdrop
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import splitties.dimensions.dp
import splitties.views.backgroundColor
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
import splitties.views.dsl.core.view
import splitties.views.imageDrawable

class KeyboardPreviewUi(override val ctx: Context, val theme: Theme) : Ui {

    var intrinsicWidth: Int = -1
        private set

    var intrinsicHeight: Int = -1
        private set

    private val keyboardPrefs = AppPrefs.getInstance().keyboard
    private val keyboardHeightPercent by keyboardPrefs.keyboardHeightPercent
    private val keyboardHeightPercentLandscape by keyboardPrefs.keyboardHeightPercentLandscape
    private val keyboardSidePadding by keyboardPrefs.keyboardSidePadding
    private val keyboardSidePaddingLandscape by keyboardPrefs.keyboardSidePaddingLandscape
    private val keyboardBottomPadding by keyboardPrefs.keyboardBottomPadding
    private val keyboardBottomPaddingLandscape by keyboardPrefs.keyboardBottomPaddingLandscape

    private val keyboardSidePaddingPx: Int
        get() {
            val value = when (ctx.resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardSidePaddingLandscape
                else -> keyboardSidePadding
            }
            return ctx.dp(value)
        }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value = when (ctx.resources.configuration.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> keyboardBottomPaddingLandscape
                else -> keyboardBottomPadding
            }
            return ctx.dp(value)
        }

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
        if (previewAttached) setTheme(currentTheme, currentBackground)
    }

    private var currentTheme: Theme = theme
    private var currentBackground: Drawable? = null
    // Reuse the decoded photo while dragging sliders. Each frame gets its own mutable filter.
    private var previewPhoto: Drawable.ConstantState? = null
    private var previewAttached = false

    private val bkg = KeyboardBackdropView(ctx, preview = true).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
    }

    private val barHeight = ctx.dp(40)
    private val stripHeight get() = if (ThemeManager.glassActive) 0 else ctx.dp(KeyboardHeightDragHandle.STRIP_HEIGHT_DP)
    private val fakeKawaiiBar = view(::TextView) {
        text = ctx.getString(R.string.theme_color_preview_candidates)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(8), 0, ctx.dp(8), 0)
    }

    private var keyboardWidth = -1
    private var keyboardHeight = -1
    private lateinit var fakeKeyboardWindow: TextKeyboard

    private val fakeInputView = constraintLayout {
        add(bkg, lParams {
            centerInParent()
        })
        add(fakeKawaiiBar, lParams(height = dp(40)) {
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
            navbarBackground.unregisterOnChangeListener(navbarBkgChangeListener)
            keyBorderPref.unregisterOnChangeListener(livePreviewListener)
            keyRadiusPref.unregisterOnChangeListener(livePreviewListener)
            keyRippleEffectPref.unregisterOnChangeListener(livePreviewListener)
            super.onDetachedFromWindow()
        }
    }

    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    private fun keyboardWindowAspectRatio(): Pair<Int, Int> {
        val resources = ctx.resources
        val displayMetrics = resources.displayMetrics
        val w = displayMetrics.widthPixels
        val h = displayMetrics.heightPixels
        val hPercent = when (resources.configuration.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> keyboardHeightPercentLandscape
            else -> keyboardHeightPercent
        }
        return w to (h * hPercent / 100)
    }

    init {
        val (w, h) = keyboardWindowAspectRatio()
        keyboardWidth = w
        keyboardHeight = h
        setTheme(theme)
    }

    fun recalculateSize() {
        val (w, h) = keyboardWindowAspectRatio()
        keyboardWidth = w
        keyboardHeight = h
        fakeKeyboardWindow.updateLayoutParams<ConstraintLayout.LayoutParams> {
            height = keyboardHeight
            horizontalMargin = keyboardSidePaddingPx
        }
        intrinsicWidth = keyboardWidth
        // KawaiiBar height + WindowManager view height
        intrinsicHeight = barHeight + stripHeight + keyboardHeight
        // This preview is a card, without a second system navigation area.
        intrinsicHeight += keyboardBottomPaddingPx.coerceIn(ctx.dp(4), ctx.dp(12))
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
        fun applyTo(view: android.view.View) {
            if (view is org.fcitx.fcitx5.android.input.keyboard.KeyView) view.previewKeycaps(style)
            else if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) applyTo(view.getChildAt(index))
            }
        }
        applyTo(fakeKeyboardWindow)
        if (currentBackground == null || currentTheme is Theme.Custom) {
            // Keep an active clip and its decoder when only key appearance changes.
            val previous = backdropDraft
            backdropDraft = style
            if (previous != null && previous.brightness == style.brightness &&
                previous.photoBlur == style.photoBlur && previous.photoMotion == style.photoMotion &&
                previous.sceneryPhoto == style.sceneryPhoto && previous.waterMotion == style.waterMotion &&
                previous.celestialMotion == style.celestialMotion) {
                if (previous.tone == style.tone) return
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
        bkg.drawable?.takeIf { it !== drawable }?.setVisible(false, false)
        bkg.imageDrawable = drawable
    }

    fun setTheme(theme: Theme, background: Drawable? = null) {
        backdropDraft = null
        currentTheme = theme
        currentBackground = background
        val glass = ThemeManager.glassActive
        bkg.applyGlassOverlay(theme)
        bkg.updateLayoutParams<ConstraintLayout.LayoutParams> {
            topMargin = if (glass) 0 else barHeight + stripHeight
        }
        val photo = if (background == null && theme is Theme.Custom) theme.backgroundImage?.toDrawable() else null
        previewPhoto = photo?.constantState
        setBackground(background ?: theme.keyboardBackdrop(ctx, keyBorder, photo = photo, allowMotion = true))
        if (this::fakeKeyboardWindow.isInitialized) {
            fakeInputView.removeView(fakeKeyboardWindow)
        }
        fakeKawaiiBar.backgroundColor = if (glass) android.graphics.Color.TRANSPARENT else androidx.core.graphics.ColorUtils.compositeColors(
            theme.barWash(1f), theme.barColor
        )
        fakeKawaiiBar.setTextColor(theme.barInk)
        fakeKeyboardWindow = TextKeyboard(ctx, theme).also {
            it.onAttach()
        }
        fakeInputView.apply {
            add(fakeKeyboardWindow, lParams(matchConstraints, keyboardHeight) {
                below(fakeKawaiiBar)
                topMargin = stripHeight
                centerHorizontally(keyboardSidePaddingPx)
            })
        }
    }
}
