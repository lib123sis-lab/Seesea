/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.data.theme.panelBackground
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams as linearParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import splitties.views.setPaddingDp

sealed class ClipboardInstructionUi(override val ctx: Context, protected val theme: Theme) : Ui {

    class Enable(ctx: Context, theme: Theme) : ClipboardInstructionUi(ctx, theme) {

        private val instructionText = textView {
            setText(R.string.instruction_enable_clipboard_listening)
            setPaddingDp(12, 8, 12, 8)
            themeText(theme) { if (ThemeManager.glassActive) it.keyTextColor else it.candidateTextColor }
        }

        override val root = constraintLayout {
            panelBackground(theme) { it.barColor }
            add(instructionText, lParams(wrapContent, wrapContent) {
                topOfParent()
                bottomOfParent()
                startOfParent()
                endOfParent()
            })
        }
    }

    class Empty(ctx: Context, theme: Theme) : ClipboardInstructionUi(ctx, theme) {

        private val icon = imageView {
            imageDrawable = drawable(R.drawable.ic_baseline_content_paste_24)!!.apply {
                themeTint(theme) { if (ThemeManager.glassActive) it.keyTextColor else it.candidateTextColor }
            }
        }

        private val instructionText = textView {
            setText(R.string.instruction_copy)
            themeText(theme) { if (ThemeManager.glassActive) it.keyTextColor else it.candidateTextColor }
        }

        private val character = MascotArtworkView(ctx).apply {
            pose = MascotArtworkView.Pose.Standing
            hideWhenOriginal = true
            lifeScenesEnabled = true
            requiresInputSession = true
            animateScene = false
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        private val illustration = horizontalLayout {
            gravity = android.view.Gravity.CENTER
            add(icon, linearParams(dp(90), dp(90)))
            add(character, linearParams(dp(84), dp(84)))
        }

        override val root = constraintLayout {
            panelBackground(theme) { it.barColor }
            add(illustration, lParams(wrapContent, dp(90)) {
                topOfParent(dp(24))
                startOfParent()
                endOfParent()
            })
            add(instructionText, lParams(wrapContent, wrapContent) {
                below(illustration, dp(16))
                startOfParent()
                endOfParent()
            })
        }
    }
}
