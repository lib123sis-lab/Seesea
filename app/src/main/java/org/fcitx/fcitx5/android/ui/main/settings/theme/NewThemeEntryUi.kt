/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewOutlineProvider
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp
import splitties.resources.styledDrawable
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable

/**
 * "New theme" card. Neutral surface plus a thin outline: this is an add affordance, not one of the
 * role-coloured themes, so it must not compete with the artwork of the real cards.
 */
class NewThemeEntryUi(override val ctx: Context) : Ui {
    val text = textView {
        setText(R.string.new_theme)
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(ctx, R.color.settings_accent))
    }

    val icon = imageView {
        imageDrawable = ContextCompat.getDrawable(ctx, R.drawable.ic_baseline_plus_24)!!.apply {
            setTint(ContextCompat.getColor(ctx, R.color.settings_accent))
        }
    }

    override val root = constraintLayout {
        foreground = styledDrawable(android.R.attr.selectableItemBackground)
        background = GradientDrawable().apply {
            cornerRadius = dp(16f)
            setColor(
                MaterialColors.getColor(
                    ctx,
                    com.google.android.material.R.attr.colorSurfaceContainerLow,
                    ContextCompat.getColor(ctx, R.color.settings_header)
                )
            )
            setStroke(dp(1), ContextCompat.getColor(ctx, R.color.settings_outline))
        }
        outlineProvider = ViewOutlineProvider.BOUNDS
        add(icon, lParams(dp(24), dp(24)) {
            topOfParent()
            centerHorizontally()
            verticalBias = 0.42f
        })
        add(text, lParams(wrapContent, wrapContent) {
            below(icon, dp(4))
            centerHorizontally()
            bottomOfParent()
        })
    }
}
