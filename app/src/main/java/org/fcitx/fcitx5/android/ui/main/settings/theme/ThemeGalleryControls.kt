/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PenguinAppearance
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.data.theme.ThemeManager

internal enum class GallerySection(val title: Int, val detail: Int) {
    Classic(R.string.theme_gallery_classic, R.string.theme_gallery_classic_detail),
    Places(R.string.theme_gallery_places, R.string.theme_gallery_places_detail),
    Universe(R.string.theme_group_universe, R.string.theme_gallery_universe_detail),
    Gradient(R.string.theme_gallery_gradient, R.string.theme_gallery_gradient_detail),
    Custom(R.string.theme_gallery_custom, R.string.theme_gallery_custom_detail)
}

private fun View.color(attr: Int) = MaterialColors.getColor(this, attr)
private fun View.rounded(fill: Int, radius: Int) = GradientDrawable().also {
    it.setColor(fill)
    it.cornerRadius = dp(radius).toFloat()
}

internal fun LinearLayout.galleryControls(
    selected: PenguinAppearance,
    choose: (PenguinAppearance) -> Unit,
) {
    val primary = color(androidx.appcompat.R.attr.colorPrimary)
    val ink = color(com.google.android.material.R.attr.colorOnSurface)
    val onPrimary = color(com.google.android.material.R.attr.colorOnPrimary)
    background = rounded(androidx.core.content.ContextCompat.getColor(context, R.color.settings_header), 22)
    clipToOutline = true
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = rounded(ColorUtils.setAlphaComponent(primary, 15), 20)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        val labels = listOf(R.string.theme_group_follow_system_short, R.string.theme_gallery_light, R.string.theme_gallery_dark)
        PenguinAppearance.values().forEachIndexed { index, mode ->
            addView(TextView(context).apply {
                isSelected = selected == mode
                setText(labels[index])
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                textSize = 14f
                setTextColor(if (isSelected) onPrimary else ink)
                if (isSelected) background = rounded(primary, 28)
                setOnClickListener { choose(mode) }
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

internal fun LinearLayout.galleryLinks(presets: Int, places: Int, open: (GallerySection) -> Unit) {
    val surface = androidx.core.content.ContextCompat.getColor(context, R.color.settings_header)
    val ink = color(com.google.android.material.R.attr.colorOnSurface)
    val secondary = color(com.google.android.material.R.attr.colorOnSurfaceVariant)
    val accent = org.fcitx.fcitx5.android.ui.main.SettingsPalette.menuAccent(context)
    background = rounded(surface, 22)
    clipToOutline = true
    GallerySection.values().forEachIndexed { index, section ->
        if (index > 0) addView(View(context).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(ink, 20))
        }, MATCH_PARENT, dp(1))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 35)), null, rounded(-1, 4))
            addView(object : View(context) {
                val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent
                    style = Paint.Style.STROKE
                    strokeWidth = 1.7f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                override fun onDraw(canvas: Canvas) {
                    canvas.scale(width / 40f, height / 40f)
                    when (section) {
                        GallerySection.Classic -> {
                            canvas.drawCircle(20f, 20f, 10f, brush)
                            canvas.drawCircle(15f, 19f, 1f, brush)
                            canvas.drawCircle(20f, 15f, 1f, brush)
                            canvas.drawCircle(25f, 19f, 1f, brush)
                            canvas.drawCircle(20f, 25f, 2f, brush)
                        }
                        GallerySection.Places -> {
                            canvas.drawLine(10f, 28f, 17f, 12f, brush)
                            canvas.drawLine(17f, 12f, 21f, 19f, brush)
                            canvas.drawLine(21f, 19f, 24f, 15f, brush)
                            canvas.drawLine(24f, 15f, 30f, 28f, brush)
                            canvas.drawLine(30f, 28f, 10f, 28f, brush)
                        }
                        GallerySection.Universe -> {
                            canvas.drawCircle(20f, 20f, 8f, brush)
                            canvas.rotate(-28f, 20f, 20f)
                            canvas.drawOval(7f, 17f, 33f, 23f, brush)
                        }
                        GallerySection.Gradient -> {
                            canvas.drawCircle(17f, 17f, 6.8f, brush)
                            canvas.drawCircle(23f, 23f, 6.8f, brush)
                        }
                        GallerySection.Custom -> {
                            canvas.drawLine(20f, 12f, 20f, 28f, brush)
                            canvas.drawLine(12f, 20f, 28f, 20f, brush)
                        }
                    }
                }
            }.apply { background = rounded(ColorUtils.setAlphaComponent(accent, 32), 20) }, dp(40), dp(40))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                addView(TextView(context).apply {
                    setText(section.title)
                    textSize = 16f
                    setTextColor(ink)
                })
                addView(TextView(context).apply {
                    text = context.getString(section.detail, when (section) {
                        GallerySection.Classic -> presets
                        GallerySection.Gradient -> org.fcitx.fcitx5.android.data.theme.ThemeManager.GradientThemes.count { !it.isDark }
                        GallerySection.Universe -> ThemeManager.UniverseThemes.size
                        else -> places
                    })
                    textSize = 12f
                    setTextColor(secondary)
                })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = "›"
                textSize = 22f
                setTextColor(secondary)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            setOnClickListener { open(section) }
        }, MATCH_PARENT, WRAP_CONTENT)
    }
}

internal fun LinearLayout.galleryFont(open: () -> Unit) {
    val family = ThemeManager.prefs.keyboardFontFamily.getValue()
    val current = if (family == KeyboardFontFamily.Imported)
        AppearanceFonts.label(context, AppearanceFonts.selected(context))
    else context.getString(family.stringRes)
    galleryRow(R.id.library_open, R.string.library_font, open).text = current
}

internal fun LinearLayout.galleryImageRow(open: () -> Unit, bind: (TextView) -> Unit) {
    bind(galleryRow(R.id.candidate_bar_background, R.string.i18n_models_kb_background, open))
}

private fun LinearLayout.galleryRow(rowId: Int, title: Int, open: () -> Unit): TextView {
    val detail = TextView(context).apply {
        gravity = Gravity.END
        textSize = 14f
        setPadding(dp(8), 0, 0, 0)
        if (rowId != R.id.candidate_bar_background) {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        minimumHeight = dp(50)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color(androidx.appcompat.R.attr.colorPrimary), 30)), null, rounded(-1, 4))
        id = rowId
        setOnClickListener { open() }
        addView(TextView(context).apply {
            setText(title)
            textSize = 16f
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
        })
        addView(detail, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(context).apply { text = "  ›"; textSize = 20f })
    }, MATCH_PARENT, WRAP_CONTENT)
    return detail
}
