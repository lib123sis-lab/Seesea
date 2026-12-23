// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.ThemePrefs
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.ui.common.ImeDialogColors
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder
import org.fcitx.fcitx5.android.ui.common.materialThemedContext

internal object LiftTools {
    const val LEFT = "lift-left"
    const val RIGHT = "lift-right"
    const val PORTRAIT = "lift-portrait"
    const val LANDSCAPE = "lift-landscape"
    const val MIN_HEIGHT = 28
    private val ids = ToolbarLayout.LIFT_TOOLS

    fun height(context: Context, landscape: Boolean): Int {
        val key = if (landscape) LANDSCAPE else PORTRAIT
        return ToolbarPreferences.preferences(context).getInt(key, 0).coerceIn(0, ToolbarLayout.liftLimit(landscape))
    }

    fun labels(context: Context) = ToolbarPreferences.toolLabels(context).apply {
        put("night", context.getString(R.string.i18n_misc_theme_appearance))
        put("script", context.getString(R.string.lift_script))
        put("settings", context.getString(R.string.open_input_method_settings))
        keys.retainAll(ids.filter { ToolbarPreferences.available(context, it) }.toSet())
    }

    fun selected(context: Context, left: Boolean, options: Set<String>): String {
        val fallback = if (left) "clipboard" else "voice"
        return ToolbarPreferences.preferences(context).getString(if (left) LEFT else RIGHT, fallback)
            ?.takeIf { it in options } ?: fallback
    }

    fun icon(id: String) = when (id) {
        "penguin" -> R.drawable.ic_baseline_palette_24
        "layout" -> R.drawable.ic_baseline_keyboard_24
        "clipboard" -> R.drawable.ic_clipboard
        "translation" -> R.drawable.ic_hy_translation
        "calculator" -> R.drawable.ic_calculator
        "link" -> R.drawable.ic_baseline_sync_24
        "ink-mode" -> R.drawable.ic_baseline_edit_24
        "voice" -> R.drawable.ic_baseline_keyboard_voice_24
        "more" -> R.drawable.ic_baseline_more_horiz_24
        "night" -> when (ThemeManager.appearanceMode) {
            ThemePrefs.PenguinAppearance.Auto -> R.drawable.ic_theme_follow_system_24
            ThemePrefs.PenguinAppearance.Light -> R.drawable.ic_baseline_light_mode_24
            ThemePrefs.PenguinAppearance.Dark -> R.drawable.ic_baseline_dark_mode_24
        }
        "script" -> R.drawable.ic_fcitx_status_chttrans_simp
        "manager" -> R.drawable.ic_lift_toolbar
        else -> R.drawable.ic_baseline_settings_24
    }

    private const val INK_CENTER = "ink-center"
    fun inkShortcut(context: Context, options: Set<String>): String =
        ToolbarPreferences.preferences(context).getString(INK_CENTER, "voice")
            ?.takeIf { it in options } ?: "voice"

    fun configure(context: Context, startLeft: Boolean?, onSelected: (() -> Unit)? = null, show: (Dialog) -> Unit) {
        val ctx = materialThemedContext(context, ThemeManager.activeTheme)
        val options = labels(context)
        val current = if (startLeft == null) inkShortcut(context, options.keys)
            else selected(context, startLeft, options.keys)
        val palette = ImeDialogColors.current()
        val theme = ThemeManager.activeTheme
        val glass = ThemeManager.glassActive
        val config = ctx.resources.configuration
        val columns = when {
            config.fontScale > 1.2f || config.screenWidthDp < 350 -> 2
            config.screenWidthDp >= 560 -> 4
            else -> 3
        }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(16))
        }
        val dialog = glassDialogBuilder(ctx).setView(panel).create()
        val header = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(ctx).apply {
                setText(when (startLeft) {
                    null -> R.string.ink_center_shortcut
                    true -> R.string.lift_left
                    false -> R.string.lift_right
                })
                textSize = 19f
                setTextColor(palette.ink)
                setPadding(dp(9), 0, 0, 0)
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_toolbar_close_24)
                imageTintList = ColorStateList.valueOf(palette.secondary)
                background = null
                setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = ctx.getString(android.R.string.cancel)
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        panel.addView(header)
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = dp((resources.configuration.screenHeightDp * .61f).toInt())
                val limit = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) cap
                    else minOf(cap, View.MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
            }
        }
        scroll.addView(grid)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        for (group in options.keys.chunked(columns)) {
            val row = LinearLayout(ctx).apply { isBaselineAligned = false }
            grid.addView(row, LinearLayout.LayoutParams(-1, -2))
            repeat(columns) { index ->
                val id = group.getOrNull(index)
                val params = LinearLayout.LayoutParams(0, -1, 1f).apply {
                    val gap = ctx.dp(3)
                    setMargins(gap, gap, gap, gap)
                }
                if (id == null) {
                    row.addView(android.widget.Space(ctx), params)
                    return@repeat
                }
                val checked = id == current
                val ink = if (checked) palette.onAccent else palette.ink
                val tile = android.widget.FrameLayout(ctx).apply {
                    minimumHeight = dp(76)
                    isSelected = checked
                    isFocusable = true
                    contentDescription = options[id]
                    val radius = dp(17).toFloat()
                    val base = GradientDrawable().apply {
                        cornerRadius = radius
                        setColor(if (checked) palette.accent else palette.soft)
                        if (glass && !checked) alpha = 145
                    }
                    val face = if (glass) theme.glassKeySurface(base, radius, dp(1)) else base
                    val mask = GradientDrawable().apply { cornerRadius = radius; setColor(Color.WHITE) }
                    background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 36)), face, mask)
                    addView(TextView(ctx).apply {
                        text = when (id) {
                            "ink-mode" -> ctx.getString(R.string.i18n_m2_toolbar_handwriting)
                            "layout" -> ctx.getString(R.string.i18n_m2_toolbar_layout)
                            "settings" -> ctx.getString(R.string.lift_settings_short)
                            else -> options[id]
                        }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        gravity = Gravity.CENTER
                        textSize = 13f
                        setTextColor(ink)
                        setPadding(dp(4), dp(12), dp(4), dp(9))
                        val glyph = requireNotNull(androidx.appcompat.content.res.AppCompatResources
                            .getDrawable(ctx, icon(id))).mutate()
                        glyph.setTint(if (checked) ink else palette.accent)
                        glyph.setBounds(0, 0, dp(23), dp(23))
                        setCompoundDrawables(null, glyph, null, null)
                        compoundDrawablePadding = dp(5)
                    }, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                    if (checked) addView(android.widget.ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_baseline_check_24)
                        imageTintList = ColorStateList.valueOf(ink)
                    }, android.widget.FrameLayout.LayoutParams(dp(15), dp(15), Gravity.TOP or Gravity.END).apply {
                        topMargin = ctx.dp(6)
                        marginEnd = ctx.dp(6)
                    })
                    setOnClickListener {
                        ToolbarPreferences.preferences(context).edit()
                            .putString(when (startLeft) { null -> INK_CENTER; true -> LEFT; false -> RIGHT }, id).apply()
                        onSelected?.invoke()
                        dialog.dismiss()
                    }
                }
                row.addView(tile, params)
            }
        }
        show(dialog)
    }
}
