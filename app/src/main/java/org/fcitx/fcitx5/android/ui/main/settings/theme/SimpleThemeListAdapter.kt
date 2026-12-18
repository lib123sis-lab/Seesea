/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.data.theme.Theme

open class SimpleThemeListAdapter<T : Theme>(private val entries: List<T>) :
    RecyclerView.Adapter<SimpleThemeListAdapter.ViewHolder>() {

    class ViewHolder(
        val ui: ThemeThumbnailUi,
        itemView: View = ui.root,
        val label: TextView? = null
    ) : RecyclerView.ViewHolder(itemView)

    var selected = -1
        set(value) {
            val last = field
            field = value
            if (last != -1)
                notifyItemChanged(last)
            if (field != -1)
                notifyItemChanged(field)
        }

    val selectedTheme
        get() = selected.takeIf { it != -1 }?.let { entries[it] }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val ui = ThemeThumbnailUi(parent.context)
        // Same treatment as the main theme grid: the name sits under the preview, never over it.
        val density = parent.resources.displayMetrics.density
        val inset = (4f * density).toInt()
        val column = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, inset, inset, inset)
        }
        val thumb = FrameLayout(parent.context)
        column.addView(
            thumb,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        thumb.addView(
            ui.root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        val label = TextView(parent.context).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, (2 * density).toInt(), 0, (2 * density).toInt())
        }
        column.addView(
            label,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (18 * density).toInt()
            ).apply {
                topMargin = (12 * density).toInt()
            }
        )
        return ViewHolder(ui, column, label)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.ui.apply {
            val theme = entries[position]
            setTheme(theme)
            holder.label?.text = theme.name.substringBefore('·')
            editButton.visibility = View.GONE
            setChecked(position == selected)
            root.setOnClickListener {
                onClick(theme)
                selected = position
            }
        }
    }

    override fun getItemCount(): Int = entries.size

    open fun onClick(theme: T) {}
}