package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Typeface
import android.widget.TextView
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/** Defaults to the view's original system typeface. */
object KeyboardTypeface {
    fun apply(view: TextView, family: KeyboardFontFamily = ThemeManager.prefs.keyboardFontFamily.getValue()) {
        ThemeManager.prefs.keyboardFontColor.getValue().takeIf { it in -16777216..-1 }?.let { view.setTextColor(it) }
        val selected = AppearanceFonts.baseTypeface(view.context, family) ?: return
        val style = view.typeface?.style ?: Typeface.NORMAL
        view.typeface = Typeface.create(selected, style)
    }
}
