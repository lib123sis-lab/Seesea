// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.drawable.ColorDrawable
import android.view.View

/** The IME paints the glass once. Flat themes still need the opaque panel fallback. */
object GlassSurface {
    fun bind(view: View, theme: Theme, directInput: Boolean = false) {
        val tag = org.fcitx.fcitx5.android.R.id.glass_surface_binding
        if (view.getTag(tag) == true) return
        view.setTag(tag, true)
        fun refresh(updated: Theme) {
            if (GlassPolicy.useSharedBackdrop(ThemeManager.glassActive, directInput, updated.separateDeck)) {
                if (view.background != null) view.background = null
                return
            }
            val color = updated.barColor or android.graphics.Color.BLACK
            if ((view.background as? ColorDrawable)?.color != color) view.setBackgroundColor(color)
        }
        val listener = ThemeManager.OnThemeChangeListener { refresh(it) }
        refresh(theme)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                ThemeManager.addOnChangedListener(listener)
                listener.onThemeChange(ThemeManager.activeTheme)
            }
            override fun onViewDetachedFromWindow(v: View) {
                ThemeManager.removeOnChangedListener(listener)
            }
        })
        if (view.isAttachedToWindow) ThemeManager.addOnChangedListener(listener)
    }
}
