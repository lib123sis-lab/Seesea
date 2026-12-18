/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.views.dsl.core.Ui

/**
 * Grouped theme gallery: section headers, theme tiles and the "new theme" tile
 * share one list so headers span the whole three-column grid row.
 *
 * Every gallery theme — a preset, a Material You colour, a nature photo or a gradient — is drawn by
 * the same [Item.Card] tile: one keyboard thumbnail from [ThemeKeyboardThumbnail] with the
 * theme name underneath. The full-width character card pairs the artwork with its keyboard.
 *
 * Selection is tracked by theme name (not by flat index) so regrouping and reordering cannot desync
 * the marker. A tap only opens the preview (M-53); see [onSelectTheme].
 */
abstract class ThemeListAdapter : RecyclerView.Adapter<ThemeListAdapter.ViewHolder>() {

    class ViewHolder(val ui: Ui?, itemView: View) : RecyclerView.ViewHolder(itemView)

    sealed class Item {
        data class Header(val text: String) : Item()
        class Panel(val render: LinearLayout.() -> Unit) : Item()

        /**
         * One theme tile, shared by the gallery sections: a keyboard thumbnail
         * ([ThemeKeyboardThumbnail], through [ThemeThumbnailUi]) with the theme name underneath.
         */
        data class Card(val theme: Theme, val label: String? = null) : Item()

        /**
         * One Seesea character: a compact merged card showing a character-tinted gradient, the
         * character's real keyboard thumbnail and the full-body artwork standing on it, with the
         * name in white along the bottom. [light] and [dark] are the two variants of the same
         * character; the variant is chosen when the card is tapped.
         */
        data class Feature(val light: Theme, val dark: Theme) : Item()

        data object AddNew : Item()
    }

    private var items: List<Item> = emptyList()
    private var activeName: String? = null
    private var darkPreview = false
    private var lightName: String? = null
    private var darkName: String? = null

    /** Section rows currently rendered, in display order. */
    val rows: List<Item>
        get() = items

    fun submit(
        newItems: List<Item>,
        active: Theme?,
        light: Theme?,
        dark: Theme?
    ) {
        items = newItems
        activeName = active?.name
        darkPreview = org.fcitx.fcitx5.android.data.theme.ThemeManager.previewDark
        lightName = light?.name
        darkName = dark?.name
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val density = parent.resources.displayMetrics.density
        val inset = (4f * density).toInt()
        val labelHeight = labelBlockHeightPx(parent.context)
        val labelGap = (6f * density).toInt()
        when (viewType) {
            ADD_THEME -> {
                val ui = NewThemeEntryUi(parent.context)
                val frame = FrameLayout(parent.context).apply {
                    setPadding(inset, inset, inset, inset + labelGap + labelHeight)
                    addView(
                        ui.root,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                return ViewHolder(ui, frame)
            }
            PANEL -> return ViewHolder(null, LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = GridLayoutManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
            HEADER -> {
                val row = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((8 * density).toInt(), (6 * density).toInt(), 0, (2 * density).toInt())
                }
                val title = TextView(parent.context).apply {
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(
                        MaterialColors.getColor(
                            this,
                            androidx.appcompat.R.attr.colorPrimary
                        )
                    )
                }
                row.addView(
                    title,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                row.layoutParams = GridLayoutManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                return ViewHolder(null, row)
            }
            FEATURE -> return createFeatureCard(parent)
            THEME -> {
                val ui = ThemeThumbnailUi(parent.context)
                // The name sits under the preview; the surround keeps the tile and its neighbours
                // visually separate without tinting the artwork.
                val column = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(inset, inset, inset, inset)
                }
                column.addView(
                    ui.root,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                )
                val label = AppCompatTextView(parent.context).apply {
                    textSize = LABEL_TEXT_SIZE_SP
                    // Shrink instead of truncating: at 1.3x system font or on a 320dp screen a
                    // long name (e.g. "AMOLEDBlack") stays legible in full to the left of the
                    // ellipsis threshold.
                    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                        this, LABEL_MIN_TEXT_SIZE_SP.toInt(), LABEL_TEXT_SIZE_SP.toInt(), 1,
                        TypedValue.COMPLEX_UNIT_SP
                    )
                    gravity = Gravity.CENTER
                    maxLines = LABEL_MAX_LINES
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(
                        MaterialColors.getColor(
                            this,
                            com.google.android.material.R.attr.colorOnSurfaceVariant
                        )
                    )
                    setPadding(0, (1 * density).toInt(), 0, (1 * density).toInt())
                }
                column.addView(
                    label,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, labelHeight).apply {
                        topMargin = labelGap
                    }
                )
                // Pin the tile to the grid's own tile size. Relying on the layout manager's
                // generateDefaultLayoutParams() is equivalent today, but pinning it here makes the
                // size explicit for every card (including a 1-2 item section) and immune to a stale
                // default after a width change.
                (parent as? ResponsiveThemeListView)?.takeIf { it.itemWidth > 0 }?.let {
                    column.layoutParams = it.tileLayoutParams()
                }
                return ViewHolder(ui, column)
            }
            else -> throw IllegalArgumentException(INVALID_TYPE + viewType)
        }
    }

    /** Full-span card. Artwork and keyboard share one vertical centre. */
    private fun createFeatureCard(parent: ViewGroup): ViewHolder {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Float) = (value * density).toInt()
        // Width comes from the RecyclerView once it has been measured; before that fall back to the
        // same equal-column math the view uses: three tiles plus four *halved/rounded* gutters.
        val measured = (parent as? ResponsiveThemeListView)?.itemWidth ?: 0
        val width = if (measured > 0) {
            measured
        } else {
            val effectiveGap = ((COLUMN_GAP_DP * density / 2).toInt() * 2).toFloat()
            ((context.resources.displayMetrics.widthPixels - 4 * effectiveGap) /
                ResponsiveThemeListView.COLUMNS).toInt().coerceAtLeast(dp(72f))
        }
        val height = featureCardHeight(width)
        val artHeight = (height * FEATURE_ART_HEIGHT_RATIO).toInt()
        val keyboardHeight = (height * .65f).toInt()
        val keyboardWidth = (width * 1.58f).toInt()
        val featureCorner = dp(FEATURE_CORNER_DP.toFloat()).toFloat()

        val card = FrameLayout(context).apply {
            layoutParams = GridLayoutManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                height
            )
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, featureCorner)
                }
            }
            clipToOutline = true
            isClickable = true
        }
        val keyboard = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            elevation = dp(FEATURE_KEYBOARD_ELEVATION_DP.toFloat()).toFloat()
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(
                        0, 0, view.width, view.height,
                        FEATURE_KEYBOARD_CORNER_DP * density
                    )
                }
            }
            clipToOutline = true
        }
        card.addView(
            keyboard,
            FrameLayout.LayoutParams(
                keyboardWidth,
                keyboardHeight,
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply { marginEnd = dp(18f) }
        )
        val art = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        card.addView(
            art,
            FrameLayout.LayoutParams(
                width,
                artHeight,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        )
        // A light veil connects the label to the artwork without a black footer.
        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0x38000000, 0x00000000)
            )
            elevation = dp(FEATURE_SCRIM_ELEVATION_DP.toFloat()).toFloat()
            // Z order only: an empty outline keeps the scrim from casting its own elevated shadow
            // across the keyboard it covers.
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setEmpty()
                }
            }
        }
        card.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(FEATURE_SCRIM_HEIGHT_DP.toFloat()),
                Gravity.BOTTOM
            )
        )
        val label = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(4f), 0, dp(4f), 0)
            elevation = dp(FEATURE_LABEL_ELEVATION_DP.toFloat()).toFloat()
        }
        card.addView(
            label,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply { bottomMargin = dp(5f) }
        )
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, R.color.settings_accent))
            }
            isVisible = false
            elevation = dp(FEATURE_DOT_ELEVATION_DP.toFloat()).toFloat()
        }
        card.addView(
            dot,
            FrameLayout.LayoutParams(
                dp(FEATURE_DOT_SIZE_DP.toFloat()),
                dp(FEATURE_DOT_SIZE_DP.toFloat()),
                Gravity.BOTTOM or Gravity.END
            ).apply {
                bottomMargin = dp(8f)
                marginEnd = dp(8f)
            }
        )
        // Stroke overlay is a child so the card background can stay a clipped gradient and the
        // ripple foreground still covers the whole tile.
        val stroke = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(FEATURE_STROKE_DP.toFloat()), ContextCompat.getColor(context, R.color.settings_accent))
                setCornerRadius(featureCorner)
            }
            isVisible = false
            isClickable = false
            elevation = dp(FEATURE_STROKE_ELEVATION_DP.toFloat()).toFloat()
        }
        card.addView(
            stroke,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        return ViewHolder(null, card)
    }

    /** Lift the keyboard surface slightly while preserving the character accent. */
    private fun featureGradient(context: Context, theme: Theme): GradientDrawable {
        val accent = theme.accentKeyBackgroundColor
        val surface = mixColor(Color.WHITE, theme.keyboardColor, if (theme.isDark) .09f else .32f)
        val density = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                mixColor(accent, surface, 0.55f),
                mixColor(accent, surface, 0.20f)
            )
        ).apply {
            setCornerRadius(FEATURE_CORNER_DP * density)
        }
    }

    private fun mixColor(accent: Int, surface: Int, ratio: Float): Int {
        val inverse = 1f - ratio
        return Color.rgb(
            (Color.red(accent) * ratio + Color.red(surface) * inverse).toInt(),
            (Color.green(accent) * ratio + Color.green(surface) * inverse).toInt(),
            (Color.blue(accent) * ratio + Color.blue(surface) * inverse).toInt()
        )
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        when (val item = items.getOrNull(position)) {
            is Item.Panel -> {
                val panel = holder.itemView as LinearLayout
                panel.removeAllViews()
                panel.background = null
                panel.clipToOutline = false
                item.render(panel)
            }
            is Item.Header -> {
                (holder.itemView as LinearLayout).getChildAt(0).let { if (it is TextView) it.text = item.text }
            }
            Item.AddNew -> holder.itemView.setOnClickListener { onAddNewTheme() }
            is Item.Card -> (holder.ui as ThemeThumbnailUi).apply {
                val theme = item.theme
                setTheme(theme)
                (holder.itemView as LinearLayout).getChildAt(1).let { view ->
                    if (view is TextView) view.text = item.label ?: theme.name.substringBefore('·')
                }
                bindChecked(this, theme)
                // The tile is the click target, not only the artwork area: the label and the
                // inset around it belong to the same card.
                holder.itemView.setOnClickListener { onSelectTheme(theme) }
                // Every tile is long-pressable: the host decides between edit, duplicate as a
                // personal theme and export, so a built-in tile gets the same entry point as a
                // custom one (section 14 "长按自定义").
                holder.itemView.setOnLongClickListener {
                    onLongPressTheme(theme)
                    true
                }
                editButton.setOnClickListener {
                    if (theme is Theme.Custom) onEditTheme(theme)
                }
            }
            is Item.Feature -> {
                val card = holder.itemView as FrameLayout
                val keyboard = card.getChildAt(0) as ImageView
                val art = card.getChildAt(1) as ImageView
                val label = card.getChildAt(3) as TextView
                val dot = card.getChildAt(4)
                val stroke = card.getChildAt(5)
                val theme = if (darkPreview) item.dark else item.light
                card.background = featureGradient(card.context, theme)
                card.foreground = rippleDrawable(theme.keyPressHighlightColor)
                val keyboardParams = keyboard.layoutParams as FrameLayout.LayoutParams
                ThemeKeyboardThumbnail.bind(keyboard, theme, keyboardParams.width, keyboardParams.height)
                val bitmap = ThemeFeatureArt.load(card.resources, theme.name)
                art.setImageBitmap(bitmap)
                art.visibility = if (bitmap != null) View.VISIBLE else View.GONE
                label.setTextColor(if (theme.isDark) Color.WHITE else Color.BLACK)
                label.text = theme.name.substringBefore('·')
                val selected = item.light.name == activeName ||
                    item.dark.name == activeName ||
                    item.light.name == lightName ||
                    item.dark.name == darkName
                dot.isVisible = selected
                stroke.isVisible = selected
                card.contentDescription = label.text
                card.setOnClickListener { onSelectCharacter(item.light, item.dark) }
            }
            null -> Unit
        }
    }

    override fun getItemCount() = items.size

    /** Selection marker shared by the keyboard tiles. */
    private fun bindChecked(ui: ThemeThumbnailUi, theme: Theme) {
        ui.setChecked(
            when (theme.name) {
                darkName -> ThemeThumbnailUi.State.DarkMode
                lightName -> ThemeThumbnailUi.State.LightMode
                activeName -> ThemeThumbnailUi.State.Selected
                else -> ThemeThumbnailUi.State.Normal
            }
        )
    }

    override fun getItemViewType(position: Int) = when (val item = items.getOrNull(position)) {
        is Item.Panel -> PANEL
        is Item.Header -> HEADER
        is Item.Card -> THEME
        is Item.Feature -> FEATURE
        is Item.AddNew -> ADD_THEME
        null -> INVALID_TYPE.hashCode()
    }

    abstract fun onAddNewTheme()

    abstract fun onSelectTheme(theme: Theme)

    /** A character card was tapped; the default previews the light variant (M-53). */
    open fun onSelectCharacter(light: Theme, dark: Theme) = onSelectTheme(light)

    abstract fun onEditTheme(theme: Theme.Custom)

    /** Long-press a tile: edit it, duplicate it as a personal theme, or export it. */
    open fun onLongPressTheme(theme: Theme) {}

    abstract fun onExportTheme(theme: Theme.Custom)

    companion object {
        const val ADD_THEME = 0
        const val THEME = 1
        const val HEADER = 2
        const val FEATURE = 3
        const val PANEL = 5

        const val INVALID_TYPE = "Invalid ItemView Type: "

        const val LABEL_TEXT_SIZE_SP = 11f
        const val LABEL_MIN_TEXT_SIZE_SP = 8f
        const val LABEL_MAX_LINES = 2

        /** Compact merged character cards: height = 1.25 × width (user revision R02b). */
        private const val FEATURE_ASPECT = 1.25f

        /** Character artwork layer height and top inset inside a feature card. */
        private const val FEATURE_ART_HEIGHT_RATIO = 0.62f
        private const val FEATURE_KEYBOARD_ELEVATION_DP = 2
        private const val FEATURE_KEYBOARD_CORNER_DP = 8

        /**
         * Draw order above the elevated keyboard: scrim, white name, selection dot and stroke.
         * Elevation is also Z order, so every overlay must sit above [FEATURE_KEYBOARD_ELEVATION_DP].
         */
        private const val FEATURE_SCRIM_ELEVATION_DP = 3
        private const val FEATURE_LABEL_ELEVATION_DP = 4
        private const val FEATURE_DOT_ELEVATION_DP = 5
        private const val FEATURE_STROKE_ELEVATION_DP = 6

        private const val FEATURE_CORNER_DP = 16
        private const val FEATURE_SCRIM_HEIGHT_DP = 48
        private const val FEATURE_DOT_SIZE_DP = 10
        private const val FEATURE_STROKE_DP = 2

        /** Must match `ResponsiveThemeListView.COLUMN_GAP_DP`; used only for the pre-measure fallback. */
        private const val COLUMN_GAP_DP = 12

        /** Keyboard thumbnails are roughly 0.60× as tall as they are wide. */
        private const val THUMB_ASPECT = 0.60f

        fun isHeaderType(type: Int) = type == HEADER

        /** Rows that occupy the whole grid width instead of a single tile. */
        fun isFullSpan(type: Int) = isHeaderType(type) || type == PANEL || type == FEATURE

        /** Character cards define their own height and must not be resized to the keyboard tile height. */
        fun hasCustomHeight(type: Int) = type == FEATURE

        /** Height of a compact character card for the current column width. */
        fun featureCardHeight(widthPx: Int): Int = (widthPx * FEATURE_ASPECT).toInt()

        /**
         * Height of one label line at the current font scale. The label block is derived from the
         * font metrics instead of a fixed dp height, so large system fonts are never clipped.
         */
        fun labelLineHeightPx(ctx: Context): Int {
            val scaledDensity = ctx.resources.displayMetrics.scaledDensity
            return (LABEL_TEXT_SIZE_SP * scaledDensity * 1.35f).toInt().coerceAtLeast(1)
        }

        fun labelBlockHeightPx(ctx: Context): Int {
            val density = ctx.resources.displayMetrics.density
            return labelLineHeightPx(ctx) * LABEL_MAX_LINES + (4 * density).toInt()
        }

        /**
         * Total tile height for a given column width: the keyboard thumbnail plus the label block,
         * so narrow phones and large fonts grow the tile instead of cropping the name.
         */
        fun themeTileHeight(ctx: Context, widthPx: Int): Int {
            val density = ctx.resources.displayMetrics.density
            val thumb = (widthPx * THUMB_ASPECT).toInt()
            return thumb + labelBlockHeightPx(ctx) + (12 * density).toInt()
        }
    }
}
