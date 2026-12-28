// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.graphics.Typeface
import android.content.res.ColorStateList
import android.util.TypedValue
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.bind

/** Bottom actions share keyboard colors and system typography; touch handling stays with the caller. */
internal object HandwritingControlStyle {
    fun apply(button: MaterialButton, theme: Theme) {
        button.typeface = Typeface.DEFAULT
        button.maxLines = 1
        button.letterSpacing = 0f
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(button, 12, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        button.cornerRadius = (ThemeManager.prefs.keyRadius.getValue() * button.resources.displayMetrics.density).toInt()
        button.insetTop = 0
        button.insetBottom = 0
        button.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
        theme.bind(button) { view, palette ->
            view.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            val color = ThemeManager.prefs.fontInk(palette.keyTextColor)
            view.iconTint = ColorStateList.valueOf(color)
            view.setTextColor(color)
        }
    }
}
