/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.ui.common.settingsFill
import android.graphics.Canvas
import android.graphics.BitmapFactory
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
    Characters(R.string.theme_group_characters, R.string.i18n_theme_character_nankanhai),
    Classic(R.string.theme_gallery_classic, R.string.theme_gallery_classic_detail),
    Places(R.string.theme_gallery_places, R.string.theme_gallery_places_detail),
    Universe(R.string.theme_group_universe, R.string.theme_gallery_universe_detail),
    Gradient(R.string.theme_gallery_gradient, R.string.theme_gallery_gradient_detail),
    Custom(R.string.theme_gallery_custom, R.string.theme_gallery_custom_detail)
}

private fun View.color(attr: Int) = MaterialColors.getColor(this, attr)
private fun View.rounded(fill: Int, radius: Int, card: Boolean = false) = GradientDrawable().also {
    if (card) it.settingsFill(context, fill) else it.setColor(fill)
    it.cornerRadius = dp(radius).toFloat()
}

internal fun LinearLayout.galleryControls(
    selected: PenguinAppearance,
    choose: (PenguinAppearance) -> Unit,
) {
    val primary = color(androidx.appcompat.R.attr.colorPrimary)
    val ink = color(com.google.android.material.R.attr.colorOnSurface)
    val onPrimary = color(com.google.android.material.R.attr.colorOnPrimary)
    gravity = Gravity.CENTER_VERTICAL
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = rounded(ColorUtils.setAlphaComponent(primary, 21), 32)
        setPadding(dp(4), dp(2), dp(4), dp(2))
        val labels = listOf(R.string.theme_group_follow_system_short, R.string.theme_gallery_light, R.string.theme_gallery_dark)
        PenguinAppearance.values().forEachIndexed { index, mode ->
            addView(TextView(context).apply {
                isSelected = selected == mode
                text = (if (isSelected) "✓ " else "") + context.getString(labels[index])
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                textSize = 14f
                setTextColor(if (isSelected) onPrimary else ink)
                if (isSelected) background = rounded(primary, 28)
                setOnClickListener { choose(mode) }
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
    }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
}

/** Use the measured window, including split screen, to choose stacked or side-by-side panels. */
internal class GalleryOverview(context: android.content.Context) : LinearLayout(context) {
    fun populate(choose: (PenguinAppearance) -> Unit, font: () -> Unit,
                 image: () -> Unit, bind: (TextView) -> Unit,
                 open: (GallerySection) -> Unit) {
        removeAllViews()
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(androidx.core.content.ContextCompat.getColor(context, R.color.settings_header), 22, card = true)
            clipToOutline = true
            setPadding(dp(6), dp(5), dp(6), dp(3))
            galleryControls(ThemeManager.appearanceMode, choose)
            galleryFont(font)
            galleryImageRow(image, bind)
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            galleryLinks(open)
        })
    }

    init {
        isBaselineAligned = false
        setPadding(dp(12), dp(8), dp(12), dp(8))
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            setPadding(paddingLeft, paddingTop, paddingRight, bottom + dp(8))
            insets
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val wide = w >= dp(840) || (w > h && w >= dp(540))
        val tablet = (w >= dp(600) || resources.configuration.smallestScreenWidthDp >= 600) && h >= dp(440)
        val inset = maxOf(dp(12), (w - dp(if (wide) 1000 else 560)) / 2)
        if (paddingLeft != inset) setPadding(inset, paddingTop, inset, paddingBottom)
        gravity = if (tablet) Gravity.CENTER_VERTICAL else Gravity.TOP
        orientation = if (wide) HORIZONTAL else VERTICAL
        val settings = getChildAt(0) as? LinearLayout
        val rows = settings?.childCount ?: 0
        val padding = settings?.let { it.paddingTop + it.paddingBottom } ?: 0
        val available = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
        val gap = if (available < dp(500)) dp(4) else dp(10)
        val linksCount = GallerySection.values().size
        val budget = (available - if (wide) 0 else gap).coerceAtLeast(0)
        val unit = minOf(dp(if (tablet) 88 else 54), (budget - padding).coerceAtLeast(0) /
            maxOf(1, rows + linksCount))
        val settingsHeight = if (wide) minOf(budget, dp(if (tablet) 110 else 60) * rows + padding)
            else minOf(budget, unit * rows + padding)
        val linkHeight = minOf(dp(if (tablet) 94 else 72) * linksCount,
            if (wide) available else budget - settingsHeight)
        val iconSize = minOf(dp(if (tablet) 44 else 36), (linkHeight / linksCount - dp(8)).coerceAtLeast(0))
        (getChildAt(1) as? LinearLayout)?.let { links ->
            for (index in 0 until links.childCount) {
                val row = links.getChildAt(index) as? LinearLayout ?: continue
                val icon = row.getChildAt(0).layoutParams
                icon.width = iconSize
                icon.height = iconSize
            }
        }
        for (i in 0 until childCount) {
            val params = getChildAt(i).layoutParams as LinearLayout.LayoutParams
            params.width = if (wide) 0 else MATCH_PARENT
            params.height = if (i == 0) settingsHeight else linkHeight
            params.weight = if (!wide) 0f else if (i == 0) 1f else 1.2f
            params.topMargin = if (!wide && i == 1) gap else 0
            params.leftMargin = if (wide && i == 1 && layoutDirection == LAYOUT_DIRECTION_LTR) dp(8) else 0
            params.rightMargin = if (wide && i == 1 && layoutDirection == LAYOUT_DIRECTION_RTL) dp(8) else 0
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

internal fun LinearLayout.galleryLinks(
    open: (GallerySection) -> Unit
) {
    val surface = androidx.core.content.ContextCompat.getColor(context, R.color.settings_header)
    val ink = color(com.google.android.material.R.attr.colorOnSurface)
    val accent = org.fcitx.fcitx5.android.ui.main.SettingsPalette.menuAccent(context)
    val secondary = color(com.google.android.material.R.attr.colorOnSurfaceVariant)
    background = rounded(surface, 22, card = true)
    clipToOutline = true
    val sections = GallerySection.values()
    val presets = ThemeManager.BuiltinThemes.count {
        !ThemeManager.isCharacter(it) && it !in ThemeManager.GradientThemes &&
            it !in ThemeManager.SceneryThemes && it !in ThemeManager.LandmarkThemes &&
            it !in ThemeManager.UniverseThemes
    }
    sections.forEachIndexed { index, section ->
        if (index > 0) addView(View(context).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(ink, 20))
        }, LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { marginStart = dp(60) })
        val detail = when (section) {
            GallerySection.Classic -> context.getString(section.detail, presets)
            GallerySection.Places -> context.getString(section.detail,
                ThemeManager.SceneryThemes.size, ThemeManager.LandmarkThemes.size)
            GallerySection.Universe -> context.getString(section.detail, ThemeManager.UniverseThemes.size)
            GallerySection.Gradient -> context.getString(section.detail, ThemeManager.GradientThemes.size / 2)
            GallerySection.Characters, GallerySection.Custom -> context.getString(section.detail)
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(14), 0)
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 35)),
                null, rounded(-1, 4))
            val icon = galleryIcon(section, accent)
            addView(icon, dp(36), dp(36))
            val title = TextView(context).apply {
                setText(section.title)
                textSize = 16f
                setTextColor(ink)
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val subtitle = TextView(context).apply {
                text = detail
                textSize = 13f
                setTextColor(secondary)
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            addView(object : LinearLayout(context) {
                init {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(6), 0)
                    addView(title)
                    addView(subtitle)
                }
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    subtitle.visibility = if (MeasureSpec.getSize(heightMeasureSpec) >=
                        title.lineHeight + subtitle.lineHeight + dp(6)) VISIBLE else GONE
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(TextView(context).apply {
                text = "›"
                textSize = 22f
                setTextColor(secondary)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            setOnClickListener { open(section) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    }
}

private fun LinearLayout.galleryIcon(section: GallerySection, accent: Int): View =
    object : View(context) {
        // Reuse Nan Kanhai's portrait. Only the head and scarf need to fit the
        // small circular badge, even on tablets and high-density displays.
        private val portrait = if (section == GallerySection.Characters)
            BitmapFactory.decodeResource(resources, R.drawable.setup_nan_kanhai,
                BitmapFactory.Options().apply { inSampleSize = 4 }) else null
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFilterBitmap = true
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = 1.7f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            canvas.scale(width / 40f, height / 40f)
            when (section) {
                GallerySection.Characters -> {
                    portrait?.let {
                        canvas.translate(20f, 0f)
                        val scale = 92f / it.width
                        canvas.scale(scale, scale)
                        canvas.drawBitmap(it, -it.width * .5f, 0f, brush)
                    }
                }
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
    }.apply {
        background = rounded(ColorUtils.setAlphaComponent(accent, 32), 24)
        clipToOutline = section == GallerySection.Characters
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
    val rowText = context.getColor(R.color.settings_text)
    val detail = TextView(context).apply {
        setTextColor(rowText)
        gravity = Gravity.END
        textSize = 14f
        setPadding(dp(8), 0, 0, 0)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    addView(LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        minimumHeight = dp(50)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), 0, dp(12), 0)
        background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(
            color(androidx.appcompat.R.attr.colorPrimary), 30)),
            null, rounded(-1, 12))
        id = rowId
        setOnClickListener { open() }
        val accent = color(androidx.appcompat.R.attr.colorPrimary)
        val icon = if (rowId == R.id.library_open) TextView(context).apply {
            text = "Aa"
            textSize = 15f
            setTextColor(accent)
            gravity = Gravity.CENTER_VERTICAL
        } else android.widget.ImageView(context).apply {
            setImageResource(R.drawable.ic_gallery_photo)
            setColorFilter(accent)
            setPaddingRelative(0, 0, dp(12), 0)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        }
        icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(icon, dp(32), MATCH_PARENT)
        addView(TextView(context).apply {
            setText(title)
            textSize = 16f
            setTextColor(rowText)
        })
        addView(detail, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(context).apply { text = "  ›"; textSize = 20f; setTextColor(rowText) })
    }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    return detail
}
