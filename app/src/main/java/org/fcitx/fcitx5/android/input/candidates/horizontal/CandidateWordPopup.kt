/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeContrast

internal object CandidateWordPopup {
    fun create(anchor: View, theme: Theme, canPin: Boolean, action: (Boolean) -> Unit): PopupWindow {
        val context = anchor.context
        fun dp(n: Int) = (n * context.resources.displayMetrics.density + .5f).toInt()
        val base = ColorUtils.setAlphaComponent(theme.keyboardColor, 255)
        val surface = ColorUtils.compositeColors(theme.keyBackgroundColor, base)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                if (org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) {
                    colors = intArrayOf(ColorUtils.blendARGB(surface, android.graphics.Color.WHITE, .12f),
                        ColorUtils.setAlphaComponent(surface, 238))
                    setStroke(dp(1), 0x66ffffff)
                } else setColor(surface)
            }
            clipToOutline = true
        }
        val popup = PopupWindow(content, WRAP_CONTENT, WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation = dp(8).toFloat()
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        fun row(label: Int, pin: Boolean) {
            val preferred = if (pin) theme.accentKeyBackgroundColor else theme.keyTextColor
            val ink = ThemeContrast.readableOn(surface, preferred)
            content.addView(TextView(context).apply {
                setText(label)
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                minHeight = dp(48)
                minWidth = dp(152)
                setPadding(dp(18), dp(8), dp(18), dp(8))
                setTextColor(ink)
                background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 24)), null,
                    GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(ink) })
                setOnClickListener { popup.dismiss(); action(pin) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, WRAP_CONTENT))
        }
        row(R.string.candidate_word_hide, false)
        if (canPin) row(R.string.candidate_word_first, true)
        return popup
    }
}
