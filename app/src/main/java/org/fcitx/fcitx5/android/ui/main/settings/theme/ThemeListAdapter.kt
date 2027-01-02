/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.views.dsl.core.Ui

/**
 * Grouped theme gallery: section headers, theme tiles and the "new theme" tile
 * share one list so headers span the whole three-column grid row.
 *
 * Every gallery theme — a preset, a Material You colour, or a nature photo — is drawn by
 * the same [Item.Card] tile: one keyboard thumbnail from [ThemeKeyboardThumbnail] with the
 * theme name underneath. The full-width character card pairs the artwork with its keyboard.
 *
 * Selection is tracked by theme name (not by flat index) so regrouping and reordering cannot desync
 * the marker. Artwork opens the preview. Only a custom theme's caption edits its name.
 */
abstract class ThemeListAdapter : RecyclerView.Adapter<ThemeListAdapter.ViewHolder>() {
    private val sceneClock = GallerySceneClock()

    class ViewHolder(val ui: Ui?, itemView: View) : RecyclerView.ViewHolder(itemView)

    sealed class Item {
        data class Header(val text: String) : Item()
        class Panel(val render: LinearLayout.() -> Unit) : Item()

        /**
         * One theme tile, shared by the gallery sections: a keyboard thumbnail
         * ([ThemeKeyboardThumbnail], through [ThemeThumbnailUi]) with the theme name underneath.
         */
        data class Card(val theme: Theme, val label: String? = null) : Item()

        /** Both day and night variants share a single full-width card. */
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
            FEATURE -> return ViewHolder(null, CharacterThemeCard(parent.context))
            THEME -> {
                val ui = ThemeThumbnailUi(parent.context, sceneClock)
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
                bindChecked(this, theme)
                holder.itemView.setOnClickListener { onSelectTheme(theme) }
                // Every tile is long-pressable: the host decides between edit, duplicate as a
                // personal theme and export, so a built-in tile gets the same entry point as a
                // custom one (section 14 "长按自定义").
                holder.itemView.setOnLongClickListener {
                    onLongPressTheme(theme)
                    true
                }
                val caption = (holder.itemView as LinearLayout).getChildAt(1) as TextView
                caption.text = item.label ?: ThemeLabels.of(ctx, theme)
                if (theme is Theme.Custom) {
                    caption.setOnClickListener { onRenameTheme(theme) }
                    caption.setOnLongClickListener { holder.itemView.performLongClick() }
                } else {
                    // A recycled built-in caption must let the original tile handle both gestures.
                    caption.setOnClickListener(null)
                    caption.setOnLongClickListener(null)
                    caption.isClickable = false
                    caption.isLongClickable = false
                }
                editButton.setOnClickListener {
                    if (theme is Theme.Custom) onEditTheme(theme)
                }
            }
            is Item.Feature -> {
                val card = holder.itemView as CharacterThemeCard
                val selected = item.light.name == activeName ||
                    item.dark.name == activeName ||
                    item.light.name == lightName ||
                    item.dark.name == darkName
                card.bind(if (darkPreview) item.dark else item.light, selected)
                card.setOnClickListener { onSelectCharacter(item.light, item.dark) }
            }
            null -> Unit
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        (holder.ui as? ThemeThumbnailUi)?.preview?.let { preview ->
            ThemeKeyboardThumbnail.cancel(preview)
            preview.setImageDrawable(null)
        }
        (holder.itemView as? CharacterThemeCard)?.recycle()
        super.onViewRecycled(holder)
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

    open fun onRenameTheme(theme: Theme.Custom) {}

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

        fun isHeaderType(type: Int) = type == HEADER

        /** Rows that occupy the whole grid width instead of a single tile. */
        fun isFullSpan(type: Int) = isHeaderType(type) || type == PANEL || type == FEATURE

        /** Character cards define their own height and must not be resized to the keyboard tile height. */
        fun hasCustomHeight(type: Int) = type == FEATURE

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
            val inset = (4 * density).toInt()
            val size = org.fcitx.fcitx5.android.input.keyboard.KeyboardSizing.preview(ctx)
            val previewHeight = KeyboardPreviewUi.heightPx(ctx, size)
            val displayWidth = ctx.resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val thumb = ((widthPx - 2 * inset).coerceAtLeast(1) * previewHeight / displayWidth)
            return thumb + labelBlockHeightPx(ctx) + 2 * inset + (6 * density).toInt()
        }
    }
}
