/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.*
import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.DrawableRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.wrapContent
import splitties.views.imageResource

@SuppressLint("ViewConstructor")
class ImageKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Image) :
    KeyView(ctx, theme, def) {
    val img = imageView { configure(def.src, def.variant) }

    init {
        contentDescription = when (id) {
            R.id.button_backspace -> context.getString(R.string.key_a11y_backspace)
            R.id.button_lang -> context.getString(R.string.key_a11y_switch_mode)
            R.id.button_caps -> context.getString(R.string.key_a11y_shift_off)
            R.id.button_return -> context.getString(R.string.key_a11y_return)
            else -> null
        }
        appearanceView.apply {
            add(img, lParams(wrapContent, wrapContent) {
                centerInParent()
            })
        }
    }

    fun setReturnDrawable(@DrawableRes drawable: Int) {
        img.imageResource = drawable
        val label = when (drawable) {
            R.drawable.ic_baseline_arrow_forward_24 -> R.string.key_a11y_go
            R.drawable.ic_baseline_search_24 -> R.string.key_a11y_search
            R.drawable.ic_baseline_send_24 -> R.string.key_a11y_send
            R.drawable.ic_baseline_keyboard_tab_24 -> R.string.key_a11y_next
            R.drawable.ic_baseline_done_24 -> R.string.key_a11y_done
            R.drawable.ic_baseline_keyboard_tab_reverse_24 -> R.string.key_a11y_previous
            else -> R.string.key_a11y_return
        }
        updateNativeDescription(context.getString(label))
    }
}
