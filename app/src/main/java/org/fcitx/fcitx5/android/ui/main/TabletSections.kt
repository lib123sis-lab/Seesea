// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute

internal class TabletSections(
    private val root: ConstraintLayout, private val host: View, private val nav: NavController
) {
    private val context = root.context
    private val density = root.resources.displayMetrics.density
    private fun dp(n: Int) = (density * n).toInt()
    private data class Section(val title: Int, val icon: Int, val route: SettingsRoute)
    private val items by lazy { listOf(
        Section(R.string.v2_language, R.drawable.ic_home_language, SettingsRoute.LanguageAndInput),
        Section(R.string.v2_candidates, R.drawable.ic_home_candidates, SettingsRoute.Suggestions),
        Section(R.string.v2_dict, R.drawable.ic_home_dictionary, SettingsRoute.PersonalDictionary),
        Section(R.string.v2_theme, R.drawable.ic_home_theme, SettingsRoute.Theme),
        Section(R.string.v2_keys, R.drawable.ic_home_keyboard, SettingsRoute.KeyboardOptions),
        Section(R.string.library_emoji, R.drawable.ic_home_emoji, SettingsRoute.EmojiSettings),
        Section(R.string.hy_translate, R.drawable.ic_home_translate, SettingsRoute.Translation),
        Section(R.string.v2_clip, R.drawable.ic_home_clipboard, SettingsRoute.Clipboard),
        Section(R.string.nearby_master, R.drawable.ic_home_nearby, SettingsRoute.ClipboardSync),
        Section(R.string.settings_home_row_backup, R.drawable.ic_home_backup, SettingsRoute.BackupRestore),
        Section(R.string.v2_about, R.drawable.ic_home_about, SettingsRoute.About),
    ) }
    private var rail: ScrollView? = null
    private var selected: SettingsRoute? = null
    private val themeLabel by lazy {
        val active = ThemeManager.activeTheme
        val toolbar = root.findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        TextView(context).apply {
            text = org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeLabels.of(context, active)
            textSize = 14f
            maxLines = 1
            maxWidth = dp(184)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setTextColor(context.getColor(R.color.settings_text))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(ColorUtils.setAlphaComponent(SettingsPalette.menuAccent(context), 25))
            }
            compoundDrawablePadding = dp(7)
            fun mark(icon: android.graphics.drawable.Drawable) {
                icon.setBounds(0, 0, dp(22), dp(22))
                setCompoundDrawablesRelative(icon, null, null, null)
            }
            val colors = (active as? Theme.Builtin)?.gradientColors?.toIntArray()
                ?: intArrayOf(active.backgroundColor, active.accentKeyBackgroundColor)
            mark(GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), context.getColor(R.color.settings_outline))
            })
            val activity = nav.context as? MainActivity
            if (activity != null) activity.lifecycleScope.launch {
                val bitmap = activity.presetArt?.await() ?: return@launch
                val side = minOf(bitmap.width, bitmap.height)
                val square = android.graphics.Bitmap.createBitmap(dp(22), dp(22), android.graphics.Bitmap.Config.ARGB_8888)
                val x = (bitmap.width - side) / 2
                val y = (bitmap.height - side) / 2
                android.graphics.Canvas(square).drawBitmap(bitmap, android.graphics.Rect(x, y, x + side, y + side),
                    android.graphics.Rect(0, 0, square.width, square.height),
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                mark(androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, square).apply {
                    isCircular = true
                })
            }
            toolbar.addView(this, androidx.appcompat.widget.Toolbar.LayoutParams(-2, -2,
                Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(12) })
        }
    }

    private fun build(): ScrollView {
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(4), dp(32))
        }
        items.forEach { section ->
            menu.addView(TextView(context).apply {
                text = context.getString(section.title)
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(54)
                setPaddingRelative(dp(16), dp(10), dp(10), dp(10))
                compoundDrawablePadding = dp(14)
                val icon = context.getDrawable(section.icon)!!.mutate()
                icon.setBounds(0, 0, dp(23), dp(23))
                setCompoundDrawablesRelative(icon, null, null, null)
                setOnClickListener {
                    if (nav.currentDestination?.hasRoute(section.route::class) != true) {
                        nav.navigate(section.route) {
                            popUpTo(SettingsRoute.Index) { inclusive = false }
                            launchSingleTop = true
                        }
                    }
                }
            })
        }
        return ScrollView(context).apply {
            isFillViewport = true
            addView(menu)
            addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) fit()
            }
            root.addView(this, ConstraintLayout.LayoutParams(0, 0).apply {
                startToStart = 0
                topToBottom = R.id.toolbar
                bottomToBottom = 0
            })
        }
    }

    fun fit() {
        val dest = nav.currentDestination ?: return
        val tablet = minOf(root.width, root.height) >= dp(600)
        val wide = tablet && root.width >= dp(760) && !dest.hasRoute<SettingsRoute.Index>() &&
            !dest.hasRoute<SettingsRoute.ListConfig>() && !dest.hasRoute<SettingsRoute.InputMethodConfig>() &&
            !dest.hasRoute<SettingsRoute.AddonConfig>() && !dest.hasRoute<SettingsRoute.Punctuation>()
        val width = if (wide) (root.width / 4).coerceIn(dp(200), dp(300)) else 0
        val params = host.layoutParams as ConstraintLayout.LayoutParams
        if (params.marginStart != width || params.width != 0) {
            params.width = 0
            params.marginStart = width
            host.layoutParams = params
        }
        val config = root.resources.configuration
        val splitHome = dest.hasRoute<SettingsRoute.Index>() && HomeLayout.split(config.screenWidthDp, config.screenHeightDp)
        val inset = if (dest.hasRoute<SettingsRoute.Theme>()) 0 else
            ((root.width - width - dp(if (splitHome) 1480 else 920)) / 2).coerceAtLeast(0)
        if (host.paddingLeft != inset || host.paddingRight != inset)
            host.setPadding(inset, host.paddingTop, inset, host.paddingBottom)
        if (tablet || rail != null) themeLabel.visibility = if (wide) View.VISIBLE else View.GONE
        if (!wide) {
            rail?.visibility = View.GONE
            return
        }
        val panel = rail ?: build().also { rail = it }
        panel.visibility = View.VISIBLE
        if (panel.layoutParams.width != width)
            panel.layoutParams = panel.layoutParams.apply { this.width = width }
        val next = items.find { dest.hasRoute(it.route::class) }?.route ?: when {
            dest.hasRoute<SettingsRoute.FontLibrary>() -> SettingsRoute.Theme
            dest.hasRoute<SettingsRoute.AppLicenses>() -> SettingsRoute.About
            dest.hasRoute<SettingsRoute.FuzzySounds>() ||
                dest.hasRoute<SettingsRoute.PinnedCorrections>() -> SettingsRoute.Suggestions
            dest.hasRoute<SettingsRoute.Dictionary>() -> SettingsRoute.PersonalDictionary
            dest.hasRoute<SettingsRoute.Calculator>() -> SettingsRoute.KeyboardOptions
            dest.hasRoute<SettingsRoute.ComponentLink>() -> SettingsRoute.ClipboardSync
            dest.hasRoute<SettingsRoute.KeyboardLayout>() || dest.hasRoute<SettingsRoute.KeyCustomization>() ||
                dest.hasRoute<SettingsRoute.KeySoundPicker>() ->
                SettingsRoute.KeyboardOptions
            dest.hasRoute<SettingsRoute.PinyinDict>() || dest.hasRoute<SettingsRoute.PinyinCustomPhrase>() ->
                SettingsRoute.PersonalDictionary
            else -> SettingsRoute.LanguageAndInput
        }
        val menu = panel.getChildAt(0) as LinearLayout
        val height = ((panel.height - menu.paddingTop - menu.paddingBottom) / items.size)
            .coerceIn(dp(48), dp(88))
        for (index in 0 until menu.childCount) {
            val row = menu.getChildAt(index)
            if (row.minimumHeight != height) row.minimumHeight = height
        }
        if (selected == next) return
        selected = next
        val accent = SettingsPalette.menuAccent(context)
        items.forEachIndexed { i, item ->
            val row = menu.getChildAt(i) as TextView
            row.isSelected = item.route == next
            val onAccent = if (ColorUtils.calculateLuminance(accent) > .179) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            row.setTextColor(if (row.isSelected) onAccent else context.getColor(R.color.settings_text))
            row.compoundDrawablesRelative[0].setTint(row.currentTextColor)
            row.background = if (!row.isSelected) null else GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(accent)
            }
            if (row.isSelected) row.post { row.requestRectangleOnScreen(android.graphics.Rect(0, 0, row.width, row.height)) }
        }
    }
}
