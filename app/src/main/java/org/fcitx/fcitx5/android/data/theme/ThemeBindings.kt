// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView
/** Callbacks use their target argument, never capture the view they bind. */
fun <T:Any> Theme.bind(target:T, apply:(T,Theme)->Unit) { if(this is Theme.Runtime) bind(target,apply) else apply(target,this) }
fun TextView.themeText(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setTextColor(color(t)) }
/** Keep the shared IME glass visible through headers and full-width tool panels. */
internal fun Int.panelFill() = if (ThemeManager.glassActive) android.graphics.Color.TRANSPARENT else this

internal fun View.panelBackground(theme: Theme, color: (Theme) -> Int) =
    themeBackground(theme) { color(it).panelFill() }

fun View.themeBackground(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setBackgroundColor(color(t)) }
fun View.themeBackgroundTint(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.backgroundTintList=ColorStateList.valueOf(color(t)) }
fun ImageView.themeImageTint(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.imageTintList=ColorStateList.valueOf(color(t)) }
fun Drawable.themeTint(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setTint(color(t)) }
/** Shared, high-opacity glass for raised content that overlaps the key labels. */
internal fun GradientDrawable.popupFill(theme: Theme, color: (Theme) -> Int) {
    theme.bind(this) { shape, palette ->
        val base = color(palette)
        if (ThemeManager.glassActive) {
            val light = androidx.core.graphics.ColorUtils.blendARGB(base, android.graphics.Color.WHITE, .12f)
            shape.orientation = GradientDrawable.Orientation.TOP_BOTTOM
            shape.colors = intArrayOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(light, 235),
                androidx.core.graphics.ColorUtils.setAlphaComponent(base, 204),
                androidx.core.graphics.ColorUtils.setAlphaComponent(base, 231)
            )
            shape.setStroke(1, 0x72ffffff)
        } else {
            shape.setColor(base)
            shape.setStroke(0, android.graphics.Color.TRANSPARENT)
        }
    }
}

fun GradientDrawable.themeColor(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setColor(color(t)) }
