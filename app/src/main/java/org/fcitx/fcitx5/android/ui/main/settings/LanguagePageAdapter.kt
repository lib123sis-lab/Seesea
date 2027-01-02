/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboardOptions

/** One line of the language page; the fragment rebuilds this list after every mutation. */
sealed class LanguageRow {
    internal data class KeyboardSize(val selected: CompactKeyboard.Mode) : LanguageRow() {
        val showFloatingOptions get() = selected == CompactKeyboard.Mode.FLOATING
    }
    data class Header(val title: String) : LanguageRow()
    data class Action(
        val id: String,
        val title: String,
        val summary: String?,
        val chevron: Boolean,
        val enabled: Boolean = true
    ) : LanguageRow()

    /**
     * One keyboard of the language page. It is the only reorderable row type: tap applies the
     * keyboard, the trailing button opens its row menu (move up / move down / remove) and a long
     * press starts a drag.
     */
    data class Mode(
        val key: String,
        val title: String,
        val current: Boolean
    ) : LanguageRow()

    /** Inline switch row; the switch writes straight through to [onToggle]. */
    data class Toggle(
        val id: String,
        val title: String,
        val summary: String?,
        val checked: Boolean
    ) : LanguageRow()

    /** Row that opens a single-choice (or value) dialog; [value] is the current label. */
    data class Choice(
        val id: String,
        val title: String,
        val summary: String?,
        val value: String?
    ) : LanguageRow()

    data class Note(val text: String) : LanguageRow()
    data class Error(val text: String, val retry: () -> Unit) : LanguageRow()
}

/**
 * Grouped card list: rows of one block share one rounded card and are separated by an inset
 * divider. Only the engine block is reorderable, so drag is enabled per row type instead of
 * globally.
 */
class LanguagePageAdapter(
    private val onAction: (String) -> Unit,
    private val onModeClick: (String) -> Unit = {},
    private val onModeMore: (String, View) -> Unit = { _, _ -> },
    private val onToggle: (String, Boolean) -> Unit = { _, _ -> },
    private val onChoice: (String) -> Unit = {},
    private val adaptiveRows: Boolean = false
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var rows: List<LanguageRow> = emptyList()
        private set

    /** Set by the fragment so a drag touch on the handle starts the ItemTouchHelper drag. */
    var dragStarter: ((RecyclerView.ViewHolder) -> Unit)? = null

    fun submit(next: List<LanguageRow>) {
        rows = next
        notifyDataSetChanged()
    }

    fun rowAt(position: Int): LanguageRow? = rows.getOrNull(position)

    fun move(from: Int, to: Int) {
        if (from == to) return
        val list = rows.toMutableList()
        val moved = list.removeAt(from)
        list.add(to, moved)
        rows = list
        notifyItemMoved(from, to)
    }

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = when (rows[position]) {
        is LanguageRow.KeyboardSize -> TYPE_KEYBOARD_SIZE
        is LanguageRow.Header -> TYPE_HEADER
        is LanguageRow.Action -> TYPE_ACTION
        is LanguageRow.Mode -> TYPE_MODE
        is LanguageRow.Toggle -> TYPE_TOGGLE
        is LanguageRow.Choice -> TYPE_CHOICE
        is LanguageRow.Note -> TYPE_NOTE
        is LanguageRow.Error -> TYPE_ERROR
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        return when (viewType) {
            TYPE_HEADER -> HeaderHolder(buildHeader(ctx))
            TYPE_KEYBOARD_SIZE -> CompactHolder(CompactKeyboardOptions(ctx).apply {
                if (adaptiveRows) setPadding(paddingLeft, ctx.dpValue(4), paddingRight, ctx.dpValue(4))
            })
            TYPE_NOTE -> NoteHolder(TextView(ctx).apply {
                textSize = 12f
                setPadding(ctx.dpValue(16), ctx.dpValue(6), ctx.dpValue(16), ctx.dpValue(6))
                setTextColor(secondary(ctx))
            })
            else -> buildRow(ctx)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = rows[position]
        val first = position == 0 || rows[position - 1] is LanguageRow.Header
        val last = position == rows.lastIndex || rows[position + 1] is LanguageRow.Header
        when (holder) {
            is HeaderHolder -> bindHeader(holder, row as LanguageRow.Header)
            is CompactHolder -> with(holder.options) {
                layoutParams = itemParams(bottom = groupGap(this, last))
                background = cardBackground(this, first, last, clickable = false)
                bind((row as LanguageRow.KeyboardSize).selected)
            }
            is NoteHolder -> {
                holder.text.text = (row as LanguageRow.Note).text
                holder.text.layoutParams = itemParams(bottom = groupGap(holder.text, last))
            }
            is RowHolder -> bindRow(holder, row, first, last)
        }
    }

    private fun bindHeader(holder: HeaderHolder, row: LanguageRow.Header) {
        holder.title.text = row.title
    }

    private fun bindRow(holder: RowHolder, row: LanguageRow, first: Boolean, last: Boolean) {
        val ctx = holder.card.context
        holder.title.text = when (row) {
            is LanguageRow.Action -> row.title
            is LanguageRow.Mode -> row.title
            is LanguageRow.Toggle -> row.title
            is LanguageRow.Choice -> row.title
            is LanguageRow.Error -> row.text
            else -> ""
        }
        // Generated IM config titles come from fcitx descriptions and are often long; two
        // lines keep them readable instead of cutting them off after "Enable more Characters...".
        holder.title.maxLines = when {
            adaptiveRows -> Int.MAX_VALUE
            row is LanguageRow.Toggle || row is LanguageRow.Choice -> 2
            else -> 1
        }
        val summary = when (row) {
            is LanguageRow.Action -> row.summary
            is LanguageRow.Toggle -> row.summary
            is LanguageRow.Choice -> row.summary
            else -> null
        }
        holder.summary.visibility = if (summary.isNullOrEmpty()) View.GONE else View.VISIBLE
        holder.summary.text = summary

        holder.icon.visibility = View.GONE
        holder.card.isSelected = row is LanguageRow.Mode && row.current

        val accent = ContextCompat.getColor(ctx, R.color.settings_accent)
        holder.title.setTextColor(
            if (row is LanguageRow.Mode && row.current) accent else primaryText(ctx)
        )

        holder.trailing.removeAllViews()
        var clickable = false

        fun addTrailingButton(res: Int, color: Int, description: String, action: (View) -> Unit): FrameLayout {
            val box = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(slot(ctx), slot(ctx))
                isClickable = true
                isFocusable = true
                contentDescription = description
            }
            val image = ImageView(ctx).apply {
                setImageResource(res)
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(color))
                layoutParams = FrameLayout.LayoutParams(ctx.dpValue(24), ctx.dpValue(24), Gravity.CENTER)
            }
            box.addView(image)
            box.setOnClickListener { action(it) }
            holder.trailing.addView(box)
            return box
        }

        /** M-11 / §07: single-choice marker, distinct from the navigation arrow and the switch. */
        fun addSelector(checked: Boolean) {
            val box = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(slot(ctx), slot(ctx))
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val diameter = ctx.dpValue(24)
            box.addView(View(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(diameter, diameter, Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (checked) {
                        setColor(accent)
                    } else {
                        setColor(android.graphics.Color.TRANSPARENT)
                        setStroke(ctx.dpValue(2), secondary(ctx))
                    }
                }
            })
            if (checked) {
                box.addView(ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ctx.dpValue(16), ctx.dpValue(16), Gravity.CENTER
                    )
                    setImageResource(R.drawable.ic_baseline_check_24)
                    ImageViewCompat.setImageTintList(
                        this, ColorStateList.valueOf(android.graphics.Color.WHITE)
                    )
                })
            }
            holder.trailing.addView(box)
        }

        when (row) {
            is LanguageRow.Action -> {
                clickable = row.enabled
                if (row.chevron) addTrailingButton(R.drawable.ic_seesea_chevron_right, secondary(ctx), row.title) {
                    onAction(row.id)
                }
                holder.card.setOnClickListener(if (row.enabled) View.OnClickListener { onAction(row.id) } else null)
                holder.card.isClickable = row.enabled
            }
            is LanguageRow.Mode -> {
                clickable = true
                // M-11 / §07: selector first, overflow second, matching the keyboard preview.
                // Long-press drag and the row menu keep reorder/remove available.
                addSelector(row.current)
                addTrailingButton(R.drawable.ic_seesea_more_vert, secondary(ctx), row.title) { anchor ->
                    onModeMore(row.key, anchor)
                }
                holder.card.setOnClickListener { onModeClick(row.key) }
                holder.card.setOnLongClickListener {
                    dragStarter?.invoke(holder)
                    true
                }
                holder.card.isClickable = true
            }
            is LanguageRow.Toggle -> {
                clickable = true
                val switch = LayoutInflater.from(ctx)
                    .inflate(R.layout.preference_widget_seesea_switch, holder.trailing, false) as SwitchCompat
                switch.isChecked = row.checked
                switch.setOnCheckedChangeListener { _, checked -> onToggle(row.id, checked) }
                holder.trailing.addView(switch)
                holder.card.setOnClickListener { switch.toggle() }
                holder.card.isClickable = true
            }
            is LanguageRow.Choice -> {
                clickable = true
                if (!row.value.isNullOrEmpty()) {
                    holder.trailing.addView(TextView(ctx).apply {
                        text = row.value
                        textSize = 14f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        maxWidth = dp(this, 180)
                        setTextColor(secondary(ctx))
                        setPadding(0, 0, ctx.dpValue(4), 0)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    })
                }
                addTrailingButton(R.drawable.ic_seesea_chevron_right, secondary(ctx), row.title) {
                    onChoice(row.id)
                }
                holder.card.setOnClickListener { onChoice(row.id) }
                holder.card.isClickable = true
            }
            is LanguageRow.Error -> {
                clickable = true
                holder.card.setOnClickListener { row.retry() }
                holder.card.isClickable = true
            }
            else -> {
                holder.card.setOnClickListener(null)
                holder.card.isClickable = false
            }
        }

        holder.card.background = cardBackground(
            holder.card,
            first = first,
            last = last,
            clickable = clickable
        )
        holder.divider.visibility = if (last) View.GONE else View.VISIBLE
        holder.divider.setBackgroundColor(dividerColor(ctx))
        holder.root.layoutParams = itemParams(bottom = groupGap(holder.root, last))
    }

    private fun groupGap(view: View, last: Boolean) =
        if (last) dp(view, if (adaptiveRows) 2 else 8) else 0

    private fun itemParams(bottom: Int) = RecyclerView.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = bottom }

    private fun headerView(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = itemParams(bottom = 0)
        setPadding(ctx.dpValue(4), ctx.dpValue(if (adaptiveRows) 9 else 20), 0, ctx.dpValue(4))
    }

    private fun buildHeader(ctx: Context): LinearLayout {
        val root = headerView(ctx)
        root.addView(TextView(ctx).apply {
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(secondary(ctx))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }, 0)
        return root
    }

    private class HeaderHolder(val root: LinearLayout) : RecyclerView.ViewHolder(root) {
        val title: TextView = root.getChildAt(0) as TextView
    }

    private fun buildRow(ctx: Context): RowHolder {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = itemParams(bottom = 0)
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Keep the entire 48dp control slot. In the language list, pad just the
            // text so a wrapped label can grow without adding space around the switch.
            minimumHeight = ctx.dpValue(64)
            val inset = if (adaptiveRows) 0 else ctx.dpValue(8)
            setPadding(ctx.dpValue(16), inset, ctx.dpValue(4), inset)
        }
        val icon = ImageView(ctx).apply {
            visibility = View.GONE
            setPadding(0, 0, ctx.dpValue(12), 0)
            layoutParams = LinearLayout.LayoutParams(ctx.dpValue(24), ctx.dpValue(24))
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(secondary(ctx)))
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            if (adaptiveRows) setPadding(0, ctx.dpValue(4), 0, ctx.dpValue(4))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(ctx).apply {
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val summary = TextView(ctx).apply {
            textSize = 12f
            if (!adaptiveRows) {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            setTextColor(secondary(ctx))
        }
        texts.addView(title)
        texts.addView(summary, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = ctx.dpValue(2) })
        val trailing = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                slot(ctx)
            )
        }
        card.addView(icon)
        card.addView(texts)
        card.addView(trailing)
        val divider = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ctx.dpValue(1)
            ).apply { leftMargin = ctx.dpValue(56) }
        }
        root.addView(card)
        root.addView(divider)
        return RowHolder(root, card, icon, title, summary, trailing, divider)
    }

    private class RowHolder(
        val root: LinearLayout,
        val card: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val summary: TextView,
        val trailing: LinearLayout,
        val divider: View
    ) : RecyclerView.ViewHolder(root)

    private class NoteHolder(val text: TextView) : RecyclerView.ViewHolder(text)
    private class CompactHolder(val options: CompactKeyboardOptions) : RecyclerView.ViewHolder(options)

    private fun cardBackground(view: View, first: Boolean, last: Boolean, clickable: Boolean): Drawable {
        val ctx = view.context
        val surface = MaterialColors.getColor(
            view,
            com.google.android.material.R.attr.colorSurfaceContainerLow,
            ContextCompat.getColor(ctx, R.color.settings_header)
        )
        val border = MaterialColors.getColor(
            view,
            com.google.android.material.R.attr.colorOutlineVariant,
            ContextCompat.getColor(ctx, R.color.settings_outline)
        )
        val alpha = if (ThemeManager.glassActive) 200 else 255
        val radius = (DesignTokens.Radius.settingsCard * ctx.resources.displayMetrics.density)
        val radii = floatArrayOf(
            if (first) radius else 0f, if (first) radius else 0f,
            if (first) radius else 0f, if (first) radius else 0f,
            if (last) radius else 0f, if (last) radius else 0f,
            if (last) radius else 0f, if (last) radius else 0f
        )
        val content = GradientDrawable().apply {
            setColor(ColorUtils.setAlphaComponent(surface, alpha))
            cornerRadii = radii
            setStroke(ctx.dpValue(1), ColorUtils.setAlphaComponent(border, if (ThemeManager.glassActive) 72 else 40))
        }
        if (!clickable) return content
        val mask = GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            cornerRadii = radii
        }
        val accent = ContextCompat.getColor(ctx, R.color.settings_accent)
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 40)), content, mask)
    }

    private fun primaryText(ctx: Context): Int = ContextCompat.getColor(ctx, R.color.settings_text)

    private fun secondary(ctx: Context) = ContextCompat.getColor(ctx, R.color.settings_secondary)

    private fun dividerColor(ctx: Context) = ColorUtils.setAlphaComponent(
        ContextCompat.getColor(ctx, R.color.settings_outline),
        90
    )


    private fun dp(view: View, value: Int) = (value * view.resources.displayMetrics.density).toInt()

    /** M-11b: the same 48dp slot used by the shared arrow and switch widgets. */
    private fun slot(ctx: Context) = ctx.resources.getDimensionPixelSize(R.dimen.seesea_widget_slot)

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_ACTION = 1
        const val TYPE_MODE = 2
        const val TYPE_NOTE = 5
        const val TYPE_ERROR = 6
        const val TYPE_TOGGLE = 7
        const val TYPE_CHOICE = 8
        const val TYPE_KEYBOARD_SIZE = 9
    }
}

private fun Context.dpValue(value: Int) = (value * resources.displayMetrics.density).toInt()
