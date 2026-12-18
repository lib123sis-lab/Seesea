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
fun View.themeBackground(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setBackgroundColor(color(t)) }
fun View.themeBackgroundTint(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.backgroundTintList=ColorStateList.valueOf(color(t)) }
fun ImageView.themeImageTint(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.imageTintList=ColorStateList.valueOf(color(t)) }
fun Drawable.themeTint(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setTint(color(t)) }
fun GradientDrawable.themeColor(theme:Theme, color:(Theme)->Int) = theme.bind(this) { v,t -> v.setColor(color(t)) }
