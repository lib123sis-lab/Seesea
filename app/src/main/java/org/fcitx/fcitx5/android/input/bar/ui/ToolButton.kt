/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.Shape
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.utils.borderlessRippleDrawable
import org.fcitx.fcitx5.android.utils.circlePressHighlightDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.imageResource
import splitties.views.padding

/** Both toolbar hosts follow the same character scene, including typing and tap reactions. */
internal fun toolbarCharacter(context: Context) = MascotArtworkView(context).apply {
    pose = MascotArtworkView.Pose.Typing
    animateScene = true
    requiresInputSession = true
    lifeScenesEnabled = true
    useSharedScene = true
}

/** A wide tool slot is a touch target. The marker always stays centred on the icon. */
internal fun KeyboardAccent.toolMarker(context: Context) = ShapeDrawable(object : Shape() {
    private val radius = context.dp(18).toFloat()
    override fun draw(canvas: Canvas, paint: Paint) {
        canvas.drawCircle(width / 2, height / 2, minOf(radius, width / 2, height / 2), paint)
    }
}).apply { paint.color = ColorUtils.setAlphaComponent(selection, 255) }

class ToolButton(context: Context) : CustomGestureView(context) {

    companion object {
        val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation
    }

    val image = imageView {
        isClickable = false
        isFocusable = false
        padding = dp(10)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    private var palette: Theme? = null

    constructor(context: Context, @DrawableRes icon: Int, theme: Theme) : this(context) {
        pressTarget = image
        setIcon(icon)
        theme.bind(this) { view, palette -> view.applyPalette(palette) }
        add(image, lParams(wrapContent, wrapContent, gravityCenter))
    }

    fun setIcon(@DrawableRes icon: Int) {
        image.imageResource = icon
    }

    override fun setSelected(selected: Boolean) {
        if (isSelected == selected) return
        super.setSelected(selected)
        palette?.let(::applyPalette)
    }

    private fun applyPalette(theme: Theme) {
        palette = theme
        val active = (theme as? Theme.Runtime)?.accent?.takeIf { isSelected }
        image.imageTintList = ColorStateList.valueOf(active?.selectionInk ?: theme.barInk)
        val color = active?.let { ColorUtils.setAlphaComponent(it.selectionInk, 48) }
            ?: theme.keyPressHighlightColor
        val press = if (disableAnimation) {
            circlePressHighlightDrawable(color)
        } else {
            borderlessRippleDrawable(color, dp(20))
        }
        background = if (active == null) press else LayerDrawable(arrayOf(active.toolMarker(context), press))
    }
}
