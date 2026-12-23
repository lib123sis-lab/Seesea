// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.ui.common.settingsFill
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp

/** Keep short choices and paginated sheets on the same insets, surface and heading scale. */
internal fun BottomSheetDialog.settingsPanel(@StringRes titleId: Int): LinearLayout =
    settingsPanel(context.getString(titleId))

private fun BottomSheetDialog.settingsPanel(title: CharSequence): LinearLayout {
    val ctx = context
    val inset = ctx.dp(DesignTokens.Spacing.lg)
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(inset, ctx.dp(DesignTokens.Spacing.md), inset, inset)
        addView(View(ctx).apply {
            background = GradientDrawable().apply {
                cornerRadius = ctx.dp(2f)
                setColor(ctx.getColor(R.color.settings_outline))
            }
        }, LinearLayout.LayoutParams(ctx.dp(36), ctx.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(TextView(ctx).apply {
            text = title
            textSize = DesignTokens.Type.titleSp
            setTextColor(ctx.getColor(R.color.settings_text))
            setPadding(0, inset, 0, ctx.dp(DesignTokens.Spacing.md))
            ViewCompat.setAccessibilityHeading(this, true)
        })
    }
}

internal fun android.content.Context.showSettingsActions(
    title: CharSequence, choices: List<String>, pick: (Int) -> Unit
) {
    val sheet = BottomSheetDialog(this)
    val panel = sheet.settingsPanel(title)
    val ctx = panel.context
    val ripple = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
    val rippleId = try { ripple.getResourceId(0, 0) } finally { ripple.recycle() }
    choices.forEachIndexed { index, label ->
        panel.addView(TextView(ctx).apply {
            text = label
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            minimumHeight = ctx.dp(48)
            setPadding(0, ctx.dp(8), 0, ctx.dp(8))
            setTextColor(ctx.getColor(R.color.settings_text))
            setBackgroundResource(rippleId)
            setOnClickListener {
                sheet.dismiss()
                pick(index)
            }
        })
    }
    sheet.setContentView(androidx.core.widget.NestedScrollView(ctx).apply { addView(panel) })
    sheet.showSettingsSheet()
}

internal fun BottomSheetDialog.showSettingsSheet() {
    if (org.fcitx.fcitx5.android.ui.main.SettingsPalette.isTablet(context)) {
        val config = context.resources.configuration
        behavior.maxWidth = context.dp(minOf(640, config.screenWidthDp - 48))
        behavior.maxHeight = context.dp((config.screenHeightDp * .90f).toInt())
    }
    setOnShowListener { styleSettingsSheet() }
    show()
}

internal fun BottomSheetDialog.styleSettingsSheet() {
    findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.apply {
        val radius = context.dp(DesignTokens.Radius.settingsCard).toFloat()
        background = GradientDrawable().apply {
            settingsFill(context, context.getColor(R.color.settings_header), sheet = true)
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        clipToOutline = true
    }
    behavior.state = BottomSheetBehavior.STATE_EXPANDED
}
