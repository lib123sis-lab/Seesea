/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.status

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.ControlGestures
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout

abstract class StatusAreaAdapter internal constructor(
    private val controls: ControlGestures
) : RecyclerView.Adapter<StatusAreaAdapter.Holder>() {
    inner class Holder(val ui: StatusAreaEntryUi) : RecyclerView.ViewHolder(ui.root)

    var entries: Array<StatusAreaEntry> = arrayOf()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(StatusAreaEntryUi(parent.context, theme))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = entries[position]
        holder.ui.setEntry(entry)
        // The same tool may move between the main row and More. RecyclerView animates the
        // item root, so apply the visual state to its content and reset non-tool rows too.
        val root = holder.ui.root
        if (entry.stableId in ToolbarLayout.TOOLS) {
            controls.bind(root, KeyRef("bar", "t-" + entry.stableId), itemContent = root.getChildAt(0),
                current = { entries.getOrNull(holder.bindingAdapterPosition) === entry })
        } else {
            root.setOnTouchListener(null)
            ControlGestures.bindPlainTool(root)
            ControlGestures.applyMode(root, HandleMode.ENABLED, root.getChildAt(0))
        }
        holder.ui.root.setOnLongClickListener(null)
        holder.ui.root.isLongClickable = false
        if (entry.stableId == ToolbarLayout.NIGHT_ID || entry.stableId == ToolbarLayout.COMPACT_ID ||
            (entry.stableId != "penguin" && entry.stableId in org.fcitx.fcitx5.android.data.keycustom.BarBindings.buttons)) {
            holder.ui.root.setOnLongClickListener { onToolHold(entry.stableId) }
        }
        holder.ui.root.setOnClickListener {
            onItemClick(it, entry)
        }
    }

    abstract fun onToolHold(id: String): Boolean

    abstract val theme: Theme

    override fun getItemCount() = entries.size

    abstract fun onItemClick(view: View, entry: StatusAreaEntry)
}
