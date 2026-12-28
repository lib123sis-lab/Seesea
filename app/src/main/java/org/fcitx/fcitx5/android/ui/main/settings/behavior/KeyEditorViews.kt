// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.ui.common.settingsFill
import org.fcitx.fcitx5.android.ui.main.SettingsPalette
import splitties.dimensions.dp

internal val HandleMode.labelRes: Int
    get() = when (this) {
        HandleMode.ENABLED -> R.string.key_ext_handle_enabled
        HandleMode.HIDDEN -> R.string.key_ext_handle_hidden
        HandleMode.OFF -> R.string.key_ext_handle_off
    }

internal class KeyEditorViews(val ctx: Context) {
    val accent = SettingsPalette.menuAccent(ctx)
    val card = ctx.getColor(R.color.settings_header)
    val ink = ctx.getColor(R.color.settings_text)
    val muted = ctx.getColor(R.color.settings_secondary)
    val soft = ColorUtils.blendARGB(card, accent, .10f)
    val onAccent = if (ColorUtils.calculateLuminance(accent) > .179) Color.BLACK else Color.WHITE

    fun dp(size: Int) = ctx.dp(size)
    fun str(id: Int, vararg args: Any) = ctx.getString(id, *args)
    fun shape(color: Int, radius: Int = 14) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        if (color == accent) setColor(color) else settingsFill(ctx, color)
    }

    fun stack(pad: Int = 0, surface: Boolean = false) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        isMotionEventSplittingEnabled = false
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        if (surface) background = shape(card, 22)
    }

    fun row() = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        isMotionEventSplittingEnabled = false
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }

    fun text(value: CharSequence, size: Float = 14f, color: Int = ink, bold: Boolean = false) =
        TextView(ctx).apply {
            text = value
            textSize = size
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(3), dp(4), dp(3))
        }

    fun button(value: CharSequence, selected: Boolean = false, active: Boolean = true,
               color: Int = soft, action: () -> Unit) =
        text(value, 14f, if (selected) onAccent else if (color == card) accent else ink, selected).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(6), dp(5), dp(6), dp(5))
            isFocusable = true
            isSelected = selected
            setOnClickListener { action() }
            isEnabled = active
            if (!active) alpha = .48f
            background = RippleDrawable(ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(if (selected) onAccent else accent, 52)),
                shape(if (selected) accent else color, 13), null)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            }
        }

    fun fit(label: TextView, max: Int, lines: Int = 1, min: Int = 10) {
        label.maxLines = lines
        label.ellipsize = TextUtils.TruncateAt.END
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(label, min, max, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    fun add(group: LinearLayout, child: View, top: Int = 0) {
        group.addView(child, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }

    // A wrapping horizontal row measures its tallest cell, then stretches its peers to match.
    fun share(group: LinearLayout, child: View, ratio: Float = 1f, height: Int = -1, gap: Int = 2) {
        group.addView(child, LinearLayout.LayoutParams(0, if (height > 0) dp(height) else height, ratio).apply {
            setMargins(dp(gap), dp(gap), dp(gap), dp(gap))
        })
    }

    fun <T> grid(parent: LinearLayout, items: List<T>, columns: Int, make: (T) -> View) {
        for (part in items.chunked(columns)) {
            val band = row()
            part.forEach { share(band, make(it)) }
            if (items.size > columns) repeat(columns - part.size) { share(band, View(ctx)) }
            add(parent, band)
        }
    }
}
