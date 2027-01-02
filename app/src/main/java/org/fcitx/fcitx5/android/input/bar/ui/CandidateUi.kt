/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ControlGestures
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.after
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add

class CandidateUi(override val ctx: Context, internal val theme: Theme, private val horizontalView: View) : Ui {
    internal companion object {
        const val TOOLBAR_DP = 44
        const val EXPAND_DP = 40
    }


    /**
     * 左三点在同一行切换工具和候选，保持组合串和候选宽度。
     * 固定宽度、不参与候选词的收缩，窄屏也点得到。
     */
    val toolbarButton = ToolButton(ctx, R.drawable.ic_seesea_more_vert, theme).apply {
        contentDescription = ctx.getString(R.string.i18n_m2_bar_show_toolbar)
    }

    private val expandMode = KeyBindings.handleMode(ctx, KeyRef("bar", "expand"))
    val expandButton = ToolButton(ctx, R.drawable.ic_baseline_expand_more_24, theme).apply {
        id = R.id.expand_candidate_btn
        visibility = View.INVISIBLE
    }

    internal val speaker = android.widget.ImageButton(ctx).apply {
        id = View.generateViewId()
        background = null
        visibility = View.GONE
        isFocusable = false
    }

    internal val tools = LinearLayout(ctx).apply {
        isBaselineAligned = false
        visibility = View.INVISIBLE
    }

    internal fun showTools(show: Boolean) {
        // INVISIBLE keeps both the candidate measurements and the page offset intact.
        horizontalView.visibility = if (show) View.INVISIBLE else View.VISIBLE
        tools.visibility = if (show) View.VISIBLE else View.INVISIBLE
        // The character toolbar keeps the dots unfilled, including with a custom accent.
        toolbarButton.isSelected = show && !ThemeManager.isCharacter(theme)
        toolbarButton.contentDescription = ctx.getString(
            if (show) R.string.i18n_m2_bar_return_candidates else R.string.i18n_m2_bar_show_toolbar)
    }

    override val root = ctx.constraintLayout {
        add(toolbarButton, lParams(dp(TOOLBAR_DP), dp(DesignTokens.Size.touchTarget)) {
            centerVertically()
            startOfParent()
        })
        // §12：320dp + 字体 1.3 时给候选多留 8dp；40dp 槽 + ToolButton 自带内边距仍可点。
        add(expandButton, lParams(dp(EXPAND_DP), dp(DesignTokens.Size.touchTarget)) {
            centerVertically()
            endOfParent()
        })
        expandButton.minimumWidth = dp(EXPAND_DP)
        add(speaker, lParams(dp(DesignTokens.Size.touchTarget), dp(DesignTokens.Size.touchTarget)) {
            before(expandButton)
            centerVertically()
        })
        add(horizontalView, lParams {
            centerVertically()
            after(toolbarButton)
            before(speaker)
        })
        add(tools, lParams(0, dp(DesignTokens.Size.touchTarget)) {
            centerVertically()
            after(toolbarButton)
            before(speaker)
        })
    }

    /**
     * §12：不再用 INVISIBLE/GONE 切换（会触发 0×0 布局），改为常驻 40dp 槽 + alpha 显隐。
     */
    internal fun setExpandVisible(show: Boolean) {
        // 常驻槽位：alpha 控制显隐，但视图本身必须 VISIBLE，否则 INVISIBLE 的槽位
        // 既画不出来也收不到点击（M-32 展开入口因此打不开面板）。
        expandButton.visibility = View.VISIBLE
        ControlGestures.applyMode(expandButton, if (show) expandMode else HandleMode.OFF)
        expandButton.isClickable = expandButton.isEnabled
    }

    /**
     * §12：槽位 visible 但 width=0 会被判成「看不见也点不到」；每次状态推送后把固定宽度钉回去。
     */
    internal fun ensureExpandSlotWidth() {
        val target = ctx.dp(EXPAND_DP)
        val lp = expandButton.layoutParams
        if (lp != null && lp.width != target) {
            lp.width = target
            expandButton.layoutParams = lp
            expandButton.requestLayout()
        }
    }

    internal fun expandSlotLayout(): String = "${expandButton.width}x${expandButton.height}"
}
