/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.utils.DeviceUtil
import org.fcitx.fcitx5.android.utils.item
import splitties.resources.styledColor
import kotlin.math.min

abstract class ClipboardAdapter(
    private val theme: Theme,
    private val entryRadius: Float,
    private val maskSensitive: Boolean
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

        /**
         * excerpt text to show on ClipboardEntryUi, to reduce render time of very long text
         * @param str text to excerpt
         * @param mask mask text content with "•"
         * @param lines max output lines
         * @param chars max chars per output line
         */
        fun excerptText(
            str: String,
            mask: Boolean = false,
            lines: Int = 4,
            chars: Int = 128
        ): String = buildString {
            val length = str.length
            var lineBreak = -1
            for (i in 1..lines) {
                val start = lineBreak + 1   // skip previous '\n'
                val excerptEnd = min(start + chars, length)
                lineBreak = str.indexOf('\n', start)
                if (lineBreak < 0) {
                    // no line breaks remaining, substring to end of text
                    if (mask) {
                        append(ClipboardEntry.BULLET.repeat(excerptEnd - start))
                    } else {
                        append(str.substring(start, excerptEnd))
                    }
                    break
                } else {
                    val end = min(excerptEnd, lineBreak)
                    // append one line exactly
                    if (mask) {
                        append(ClipboardEntry.BULLET.repeat(end - start))
                    } else {
                        appendLine(str.substring(start, end))
                    }
                }
            }
        }
    }

    private var popupMenu: PopupMenu? = null

    /**
     * Host-side long-press handler. Returning `true` means the host showed its own in-window
     * actions, so the popup menu below (which may lack a usable window token inside the IME) is
     * skipped entirely.
     */
    var selectionIndex: (Int) -> Int = { -1 }
    var entryMenuHost: ((ClipboardEntry) -> Boolean)? = null

    class ViewHolder(val entryUi: ClipboardEntryUi) : RecyclerView.ViewHolder(entryUi.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ClipboardEntryUi(parent.context, theme, entryRadius))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = getItem(position) ?: return
        with(holder.entryUi) {
            // G15：命中的条目多一个副动作标签（打开/拨号/写邮件/地图）。
            // 标签只做输入法内部的事：记录动作类型（不记录内容）后，走与普通点按完全相同的
            // 「提交到当前输入框」路径；这里刻意不启动拨号/浏览器/地图 Activity，原因见
            // ClipboardEntryUi.setEntry 的注释。
            val masked = entry.sensitive && maskSensitive
            val suggestion = if (masked) null else ClipboardSmartActions.classify(entry.text)
            val order = selectionIndex(entry.id)
            val label = if (masked) ClipboardEntry.BULLET.repeat(6) else excerptText(entry.text)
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
                // The row (and the hosting IME window) can disappear while the long-press
                // timer is still running. Building the menu synchronously in that window
                // used to crash with BadTokenException / Resources.NotFoundException, so
                // defer to the next frame, re-check the anchor and never let a menu
                // failure escape into the IME process.
                val anchor = root
                val target = entry
                if (!anchor.isAttachedToWindow) return@setOnLongClickListener true
                anchor.post {
                    if (!anchor.isAttachedToWindow || !anchor.isShown) return@post
                    if (entryMenuHost?.invoke(target) == true) return@post
                    runCatching { showEntryMenu(anchor, target) }
                        .onFailure { recordPopupFailure(anchor.context, it) }
                }
                true
            }
        }
    }

    /**
     * Builds and shows the long-press action menu for a clipboard entry.
     *
     * Kept separate from the click listener so every step (context wrapper resolution,
     * menu inflation, icon forcing, popup.show()) runs inside one recovery boundary.
     */
    private fun showEntryMenu(anchor: View, entry: ClipboardEntry) {
        val context = anchor.context
        val popup = org.fcitx.fcitx5.android.ui.common.glassPopup(context, anchor)
        val menu = popup.menu
        val iconTint = context.styledColor(android.R.attr.colorControlNormal)
        if (entry.pinned) {
            menu.item(R.string.unpin, R.drawable.ic_outline_push_pin_24, iconTint) {
                onUnpin(entry.id)
            }
        } else {
            menu.item(R.string.pin, R.drawable.ic_baseline_push_pin_24, iconTint) {
                onPin(entry.id)
            }
        }
        menu.add(context.getString(R.string.i18n_input_clip_send_paired)).setOnMenuItemClickListener { onSend(entry); true }
        org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode.extract(entry.text)?.let { code ->
            menu.add(context.getString(R.string.i18n_input_clip_send_code)).setOnMenuItemClickListener { onSendCode(code); true }
        }
        menu.item(R.string.edit, R.drawable.ic_baseline_edit_24, iconTint) {
            onEdit(entry.id)
        }
        menu.item(R.string.share, R.drawable.ic_baseline_share_24, iconTint) {
            onShare(entry)
        }
        menu.item(R.string.delete, R.drawable.ic_baseline_delete_24, iconTint) {
            onDelete(entry.id)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !DeviceUtil.isSamsungOneUI && !DeviceUtil.isFlyme) {
            popup.setForceShowIcon(true)
        }
        popup.setOnDismissListener {
            if (it === popupMenu) popupMenu = null
        }
        popupMenu?.dismiss()
        popupMenu = popup
        try {
            popup.show()
        } catch (e: Exception) {
            popupMenu = null
            recordPopupFailure(context, e)
        }
    }

    fun getEntryAt(position: Int) = getItem(position)

    private fun recordPopupFailure(context: android.content.Context, error: Throwable) {
        timber.log.Timber.w(error, "Clipboard action menu could not be shown")
    }

    fun onDetached() {
        popupMenu?.dismiss()
        popupMenu = null
    }

    open fun onSend(entry: ClipboardEntry) {}

    open fun onSendCode(code: String) {}

    abstract fun onPaste(entry: ClipboardEntry)

    abstract fun onPin(id: Int)

    abstract fun onUnpin(id: Int)

    abstract fun onEdit(id: Int)

    abstract fun onShare(entry: ClipboardEntry)

    abstract fun onDelete(id: Int)

}
