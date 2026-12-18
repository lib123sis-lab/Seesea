// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.R

/**
 * M-12 / §07：动态列表的空态。
 *
 * 规则：只有列表本身带"添加"动作（[BaseDynamicListUi.Mode.FreeAdd] / 有候选的
 * [BaseDynamicListUi.Mode.ChooseOne]）时才出现；只读列表（Immutable）或没有候选项的
 * ChooseOne 连空态卡片都不显示，避免出现一个点不动的假入口。
 *
 * 空态里的按钮复用页面已有的添加动作，因此不存在第二套写入路径。
 */
internal class DynamicListEmptyStateUi(
    context: Context,
    onAction: () -> Unit,
) {

    private val density = context.resources.displayMetrics.density

    private val title = android.widget.TextView(context).apply {
        text = context.getString(R.string.dynamic_list_empty_title)
        textSize = 17f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(SeeseaControlState.textPrimary(context))
        gravity = Gravity.CENTER
    }

    val action = MaterialButton(context).apply {
        text = context.getString(R.string.add)
        isAllCaps = false
        minWidth = 0
        setOnClickListener { onAction() }
    }

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(24), dp(24), dp(20))
        setBackgroundResource(R.drawable.seesea_empty_state_card)
        visibility = View.GONE
        addView(title)
        addView(action, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    /** Kept for symmetry with future copy changes; current empty copy is title-only. */
    fun setVisible(visible: Boolean) {
        root.visibility = if (visible) View.VISIBLE else View.GONE
        action.isEnabled = visible
    }
}
