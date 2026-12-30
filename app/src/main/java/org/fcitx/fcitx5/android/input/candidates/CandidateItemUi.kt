/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.theme.ThemeManager

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.text.Layout
import android.text.TextUtils
import android.widget.TextView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.ui.common.candidateSurfaceDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import kotlin.math.ceil

class CandidateItemUi(
    override val ctx: Context,
    private val theme: Theme,
    expanded: Boolean = false,
) : Ui {

    /** Item 33: true while this cell shows a keyboard-local (nine-key shorthand) candidate. */
    private class Source(var local: Boolean = false)
    private val source = Source()

    val text: TextView = view(::CandidateLabel) {
        CandidateTypography.applyLabel(this)
        isSingleLine = true
        // Constrain alignment to the chip. Android otherwise centers some fonts in
        // the full horizontal scrolling extent before it corrects scrollX.
        setHorizontallyScrolling(false)
        if (expanded) {
            val inset = ctx.dp(CandidateTypography.WORD_INSET_DP)
            setPaddingRelative(inset, 0, inset, 0)
        }
        ellipsize = TextUtils.TruncateAt.END
        gravity = gravityCenter
        theme.bind(this) { label, palette -> label.applyCandidateInk(palette) }
    }

    override val root = view(::CustomGestureView) {
        pressTarget = this@CandidateItemUi.text
        // The runtime palette outlives expanded windows. Its callback must not retain
        // CandidateItemUi -> root (the weak key) -> adapter -> the entire closed window.
        val tint = source
        theme.bind(this) { view, palette ->
            view.background = candidateSurfaceDrawable(palette, tint.local)
        }

        /**
         * candidate long press feedback is handled by [org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent.showCandidateActionMenu]
         */
        longPressFeedbackEnabled = false

        add(text, lParams(wrapContent, wrapContent) {
            gravity = gravityCenter
        })
    }

    /**
     * Item 33: re-tint the chip when its source changes. The theme binding above reads the same
     * field, so a later palette update keeps the local tint without re-registering the target.
     */
    fun setLocalSource(local: Boolean) {
        if (source.local == local) return
        source.local = local
        root.background = candidateSurfaceDrawable(theme, local)
    }

    /**
     * U4: natural width of this chip's current text (decorated text included), plus the horizontal
     * padding of both the text view and the chip surface. Used to give the first candidate at
     * least its content width instead of an equal share that would shrink the glyphs.
     */
    fun contentWidthPx(label: CharSequence = text.text): Int {
        val textWidth = ceil(
            Layout.getDesiredWidth(label, text.paint) / text.textScaleX.coerceAtLeast(.01f)
        ).toInt()
        return textWidth + text.paddingLeft + text.paddingRight +
                root.paddingLeft + root.paddingRight
    }
}
