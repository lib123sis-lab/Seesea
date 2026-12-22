/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Canvas
import org.fcitx.fcitx5.android.data.theme.KeyboardAppearance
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
import org.fcitx.fcitx5.android.data.theme.Theme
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
    fun populate(character: Theme, choose: (PenguinAppearance) -> Unit, font: () -> Unit,
                 image: () -> Unit, bind: (TextView) -> Unit, extra: LinearLayout.() -> Unit,
                 preview: () -> Unit, open: (GallerySection) -> Unit) {
        removeAllViews()
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                background = rounded(androidx.core.content.ContextCompat.getColor(context, R.color.settings_header), 22)
                clipToOutline = true
                setPadding(dp(6), dp(5), dp(6), dp(3))
                galleryControls(ThemeManager.appearanceMode, choose)
                galleryFont(font)
                galleryImageRow(image, bind)
                extra()
            })
            addView(characterCard(character, preview))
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
        val controls = getChildAt(0) as? LinearLayout
        val settings = controls?.getChildAt(0) as? LinearLayout
        val rows = settings?.let { panel ->
            (0 until panel.childCount).count { panel.getChildAt(it).visibility != GONE }
        } ?: 0
        val available = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
        val gap = if (available < dp(500)) dp(4) else dp(10)
        val budget = (available - gap * (if (wide) 1 else 2)).coerceAtLeast(0)
        val count = rows + if (wide) 1 else 6
        val unit = minOf(dp(if (tablet) 88 else 48), (budget - dp(8)).coerceAtLeast(0) / count)
        val settingsHeight = minOf(budget, unit * rows + dp(8))
        val heroHeight = minOf(dp(if (tablet) 260 else 124), (budget - settingsHeight - (if (wide) 0 else unit * 5)).coerceAtLeast(0))
        settings?.layoutParams?.height = settingsHeight
        (controls?.getChildAt(1)?.layoutParams as? LinearLayout.LayoutParams)?.apply {
            height = heroHeight
            topMargin = gap
        }
        val controlHeight = heroHeight + gap + settingsHeight
        val linkHeight = if (wide && tablet) controlHeight
            else minOf(dp(if (tablet) 94 else 62) * 5, if (wide) available else budget - heroHeight - settingsHeight)
        val iconSize = minOf(dp(if (tablet) 44 else 36), (linkHeight / 5 - dp(8)).coerceAtLeast(0))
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
            params.height = if (i == 0) controlHeight else linkHeight
            params.weight = if (!wide) 0f else if (i == 0) 1f else 1.2f
            params.topMargin = if (!wide && i == 1) gap else 0
            params.leftMargin = if (wide && i == 1 && layoutDirection == LAYOUT_DIRECTION_LTR) dp(8) else 0
            params.rightMargin = if (wide && i == 1 && layoutDirection == LAYOUT_DIRECTION_RTL) dp(8) else 0
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

private fun LinearLayout.characterCard(character: Theme, preview: () -> Unit): View {
    val appearance = KeyboardAppearance.capture(context, character, ThemeManager.prefs.keyBorder.getValue())
    val deck = if (appearance.border) character.backgroundColor else character.keyboardColor
    fun ink(color: Int) = appearance.style.readableInk(color, 0, deck)
    val accent = character.accentKeyBackgroundColor
    return LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), 0, dp(10), 0)
        background = appearance.backdrop(context)
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(22).toFloat())
            }
        }
        clipToOutline = true
        val edge = rounded(0, 22).apply { setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 88)) }
        foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 36)),
            edge, rounded(-1, 22))
        isSelected = ThemeManager.isCharacter(ThemeManager.activeTheme)
        val name = character.name.substringBefore('·')
        contentDescription = context.getString(R.string.i18n_misc_theme_preview, name)
        setOnClickListener { preview() }
        addView(object : LinearLayout(context) {
            val caption = TextView(context).apply {
                setText(R.string.theme_group_characters)
                setTextColor(ink(accent))
                textSize = 12f
                letterSpacing = 0.08f
                setSingleLine()
            }
            val heading = TextView(context).apply {
                text = name
                setTextColor(ink(character.keyTextColor))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setSingleLine()
            }
            init {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                addView(caption)
                addView(heading)
            }
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val h = MeasureSpec.getSize(heightMeasureSpec)
                caption.visibility = if (h >= dp(76)) VISIBLE else GONE
                heading.textSize = if (h >= dp(76)) 26f else 18f
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        addView(object : android.widget.ImageView(context) {
            val brush = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val radius = minOf(height * .52f, width * .44f)
                brush.color = ColorUtils.setAlphaComponent(accent, 32)
                canvas.drawCircle(width / 2f, height * .56f, radius, brush)
                brush.color = ColorUtils.setAlphaComponent(accent, 68)
                canvas.drawCircle(width * .11f, height * .22f, dp(3).toFloat(), brush)
                canvas.drawCircle(width * .89f, height * .69f, dp(5).toFloat(), brush)
                super.onDraw(canvas)
            }
        }.apply {
            setImageBitmap(ThemeFeatureArt.load(resources, character.name))
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(0, dp(2), 0, dp(2))
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, .85f))
        addView(TextView(context).apply {
            text = "›"
            textSize = 26f
            setTextColor(ink(character.keyTextColor))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }
}

internal fun LinearLayout.galleryLinks(
    open: (GallerySection) -> Unit
) {
    val surface = androidx.core.content.ContextCompat.getColor(context, R.color.settings_header)
    val ink = color(com.google.android.material.R.attr.colorOnSurface)
    val accent = org.fcitx.fcitx5.android.ui.main.SettingsPalette.menuAccent(context)
    val secondary = color(com.google.android.material.R.attr.colorOnSurfaceVariant)
    background = rounded(surface, 22)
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
                ThemeManager.SceneryThemes.size + ThemeManager.LandmarkThemes.size)
            GallerySection.Universe -> context.getString(section.detail, ThemeManager.UniverseThemes.size)
            GallerySection.Gradient -> context.getString(section.detail, ThemeManager.GradientThemes.size / 2)
            GallerySection.Custom -> context.getString(section.detail)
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
    }.apply { background = rounded(ColorUtils.setAlphaComponent(accent, 32), 20) }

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
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
        })
        addView(detail, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(context).apply { text = "  ›"; textSize = 20f })
    }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    return detail
}
