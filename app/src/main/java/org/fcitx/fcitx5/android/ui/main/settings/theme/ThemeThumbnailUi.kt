/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.view.Gravity
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.view
import splitties.views.imageResource
import splitties.views.setPaddingDp

/** Some settings overlays supply a different primary and on-primary pair. */
object ThemeContrast {
    fun readableOn(background: Int, preferred: Int): Int {
        val base = ColorUtils.setAlphaComponent(background, 255)
        if (ColorUtils.calculateContrast(preferred, base) >= 4.5) return preferred
        return if (ColorUtils.calculateContrast(Color.WHITE, base) >= 4.5) Color.WHITE else Color.BLACK
    }
}

/** All gallery sections share the same live-keyboard snapshot and selection affordances. */
class ThemeThumbnailUi internal constructor(override val ctx: Context, clock: GallerySceneClock?) : Ui {
    constructor(ctx: Context) : this(ctx, null)
    enum class State { Normal, Selected, LightMode, DarkMode }

    private var theme: Theme? = null
    private var renderedSize = 0

    /** Keyboard tile for [theme]. */
    val preview: ImageView = if (clock != null) GallerySceneView(ctx, clock) else imageView {
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    /** Selection dot; the glyph inside is [checkMark], so the marker reads as a dot + icon pair. */
    val checkDot = view(::View)

    val checkMark = imageView {
        setPaddingDp(4, 4, 4, 4)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    val editButton = imageView {
        setPaddingDp(14, 14, 14, 14)
        scaleType = ImageView.ScaleType.FIT_CENTER
        imageResource = R.drawable.ic_baseline_edit_24
    }

    val dynamicIcon = imageView {
        setPaddingDp(5, 5, 5, 5)
        scaleType = ImageView.ScaleType.FIT_CENTER
        imageResource = R.drawable.ic_baseline_auto_awesome_24
    }

    override val root = FrameLayout(ctx).apply {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, ctx.dp(12f))
            }
        }
        clipToOutline = true
        elevation = dp(2f)
        addView(preview, FrameLayout.LayoutParams(-1, -1))
        fun corner() = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
            topMargin = ctx.dp(6)
            marginEnd = ctx.dp(6)
        }
        addView(checkDot, corner())
        addView(checkMark, corner())
        addView(editButton, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END))
        addView(dynamicIcon, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP or Gravity.START))
    }

    init {
        val primary = MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary,
            ContextCompat.getColor(ctx, R.color.settings_accent))
        checkDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(primary)
        }
        checkMark.imageTintList = ColorStateList.valueOf(ThemeContrast.readableOn(primary, MaterialColors.getColor(ctx,
            com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)))
        preview.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                renderThumbnail()
            }
        }
    }

    fun setTheme(theme: Theme) {
        ThemeKeyboardThumbnail.cancel(preview)
        this.theme = theme
        renderedSize = 0
        root.foreground = rippleDrawable(theme.keyPressHighlightColor)
        val foregroundTint = ColorStateList.valueOf(theme.altKeyTextColor)
        editButton.apply {
            visibility = if (theme is Theme.Custom) View.VISIBLE else View.GONE
            background = rippleDrawable(theme.keyPressHighlightColor)
            imageTintList = foregroundTint
        }
        dynamicIcon.apply {
            visibility =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && theme is Theme.Monet) View.VISIBLE else View.GONE
            imageTintList = foregroundTint
        }
        renderThumbnail()
    }

    private fun renderThumbnail() {
        val theme = this.theme ?: return
        val width = preview.width
        val height = preview.height
        if (width <= 0 || height <= 0) return
        val size = width * 100_003 + height
        if (size == renderedSize) return
        renderedSize = size
        ThemeKeyboardThumbnail.bind(preview, theme, width, height)
    }

    fun setChecked(checked: Boolean) = setChecked(if (checked) State.Selected else State.Normal)

    fun setChecked(state: State) {
        val visible = state != State.Normal
        checkDot.isVisible = visible
        checkMark.isVisible = visible
        checkMark.imageResource = when (state) {
            State.Normal -> 0
            State.Selected -> R.drawable.ic_baseline_check_24
            State.LightMode -> R.drawable.ic_baseline_light_mode_24
            State.DarkMode -> R.drawable.ic_baseline_dark_mode_24
        }
    }
}
