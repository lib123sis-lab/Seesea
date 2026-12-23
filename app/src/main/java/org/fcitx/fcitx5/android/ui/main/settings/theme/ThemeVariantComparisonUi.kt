/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.ui.common.settingsFill
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/** Single preview; adjustment controls use the same binder as every built-in theme. */
internal class ThemeVariantComparisonUi(
    override val ctx: Context,
    initial: Theme
) : Ui {
    private val surface = ContextCompat.getColor(ctx, R.color.settings_header)
    private val preview = KeyboardPreviewUi(ctx, initial)
    val intrinsicWidth get() = preview.intrinsicWidth
    val intrinsicHeight get() = preview.intrinsicHeight
    var onSizeMeasured: ((Int, Int) -> Unit)? = null

    private val frame = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
            cornerRadius = ctx.dp(22).toFloat()
            settingsFill(ctx, surface)
        }
        clipToOutline = true
        addView(preview.root)
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
    }
    override val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(frame, -1, ctx.dp(210))
    }

    init {
        preview.onSizeMeasured = { width, height ->
            frame.post { fit() }
            val callback = onSizeMeasured
            onSizeMeasured = null
            callback?.invoke(width, height)
        }
    }

    fun setSelectedTheme(theme: Theme, background: Drawable?) {
        preview.setTheme(theme, background)
    }
    fun previewVideo(theme: Theme.Custom, style: org.fcitx.fcitx5.android.data.theme.KeycapStyle) =
        preview.previewVideo(theme, style)

    fun render(style: org.fcitx.fcitx5.android.data.theme.KeycapStyle) = preview.previewKeycaps(style)

    private fun fit() {
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0 || frame.width <= 0) return
        val scale = frame.width.toFloat() / intrinsicWidth
        val height = (intrinsicHeight * scale + .5f).toInt()
        if (frame.layoutParams.height != height) frame.layoutParams = frame.layoutParams.apply { this.height = height }
        preview.root.apply {
            if (layoutParams.width != intrinsicWidth || layoutParams.height != intrinsicHeight)
                layoutParams = FrameLayout.LayoutParams(intrinsicWidth, intrinsicHeight)
            pivotX = 0f
            pivotY = 0f
            scaleX = scale
            scaleY = scale
        }
    }
}
