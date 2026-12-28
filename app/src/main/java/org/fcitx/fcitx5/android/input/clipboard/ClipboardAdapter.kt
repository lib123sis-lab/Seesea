/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.theme.Theme

class ClipboardAdapter(
    private val theme: Theme,
    private val entryRadius: Float,
    private val selectionIndex: (Int) -> Int,
    private val onPaste: (ClipboardEntry) -> Unit,
    private val onEntryActions: (ClipboardEntry) -> Unit,
) : PagingDataAdapter<ClipboardEntry, ClipboardAdapter.ViewHolder>(diffCallback) {

    companion object {
        private val diffCallback = object : DiffUtil.ItemCallback<ClipboardEntry>() {
            override fun areItemsTheSame(
                oldItem: ClipboardEntry,
                newItem: ClipboardEntry
            ): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(
                oldItem: ClipboardEntry,
                newItem: ClipboardEntry
            ): Boolean {
                return oldItem == newItem
            }
        }

    }

    class ViewHolder(val entryUi: ClipboardEntryUi) : RecyclerView.ViewHolder(entryUi.root) {
        var bound: ClipboardEntry? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ClipboardEntryUi(parent.context, theme, entryRadius))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = getItem(position)
        holder.bound = entry
        if (entry == null) return
        with(holder.entryUi) {
            // G15：命中的条目多一个副动作标签（打开/拨号/写邮件/地图）。
            // 标签只做输入法内部的事：记录动作类型（不记录内容）后，走与普通点按完全相同的
            // 「提交到当前输入框」路径；这里刻意不启动拨号/浏览器/地图 Activity，原因见
            // ClipboardEntryUi.setEntry 的注释。
            val suggestion = if (entry.sensitive) null else ClipboardSmartActions.classify(entry.text)
            val order = selectionIndex(entry.id)
            val label = ClipboardPreview.card(entry.text)
            root.isSelected = order >= 0
            setEntry(
                if (order >= 0) "✓  " + (order + 1) + " · " + label else label,
                entry.pinned,
                suggestion
            ) {
                timber.log.Timber.i(
                    "G15 clipboard smart action=%s entry=%d",
                    suggestion?.action,
                    entry.id
                )
                onPaste(entry)
            }
            root.setOnClickListener {
                onPaste(entry)
            }
            root.setOnLongClickListener {
                root.post {
                    if (root.isAttachedToWindow && root.isShown && holder.bound === entry) onEntryActions(entry)
                }
                true
            }
        }
    }

    fun getEntryAt(position: Int) = getItem(position)
}
