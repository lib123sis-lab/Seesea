// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.content.Context
import android.view.Gravity
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.data.theme.themeText
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.ui.common.candidateSurfaceDrawable
import splitties.dimensions.dp

/** The board and keyboard overlay use the same single-line label as typed candidates. */
internal fun handwritingCandidate(context: Context, theme: Theme) = CandidateLabel(context).apply {
    CandidateTypography.applyLabel(this)
    isSingleLine = true
    setHorizontallyScrolling(false)
    gravity = Gravity.CENTER
    minimumWidth = context.dp(DesignTokens.Size.touchTarget)
    val inset = context.dp(12)
    setPadding(inset, 0, inset, 0)
    isFocusable = true
    isHapticFeedbackEnabled = false
    theme.bind(this) { label, palette -> label.applyCandidateInk(palette) }
    theme.bind(this) { view, palette -> view.background = candidateSurfaceDrawable(palette) }
}
