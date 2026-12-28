/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.themeImageTint
import org.fcitx.fcitx5.android.data.theme.themeText
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import splitties.dimensions.dp

/**
 * One clipboard list: images and text share the same scroll and are ordered by copy time.
 *
 * Text cards keep their existing rendering (swipe to delete, long press menu, selection) by
 * delegating to [text]'s view holder; this adapter only decides where each row goes.
 */
class ClipboardListAdapter(
    private val context: android.content.Context,
    private val theme: Theme,
    private val text: ClipboardAdapter,
    private val entryRadius: Float,
    private val onImagePaste: (SyncImages.Cached) -> Unit,
    private val onImageActions: (View, ImageRow) -> Unit,
    private val onImageSwiped: (SyncImages.Cached, Boolean) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    sealed interface Row {
        val time: Long
        val pinned: Boolean
        val rank: Int get() = 0
    }

    private data class TextRow(val index: Int, override val time: Long, override val pinned: Boolean, override val rank: Int, val id: Int) : Row
    data class ImageRow(
        val image: SyncImages.Cached,
        override val pinned: Boolean,
        val bitmap: Bitmap?,
        override val time: Long,
    ) : Row

    private class ImageHolder(val card: CustomGestureView) : RecyclerView.ViewHolder(card) {
        var bound: ImageRow? = null
    }

    private val rows = ArrayList<Row>()

    /** Images currently in the list; text rows are appended by [rebuild] from the pager snapshot. */
    private var imageRows: List<ImageRow> = emptyList()

    @Suppress("NotifyDataSetChanged")
    fun submitImages(next: List<ImageRow>) {
        imageRows = next
        rebuild()
    }

    @Suppress("NotifyDataSetChanged")
    fun rebuild() {
        val texts = text.snapshot().items.mapIndexed { index, entry -> TextRow(index, entry.timestamp, entry.pinned, entry.pinRank, entry.id) }
        val merged = (texts + imageRows).sortedWith(compareByDescending<Row> { it.pinned }.thenBy { it.rank }.thenByDescending { it.time })
        rows.clear()
        rows.addAll(merged)
        notifyDataSetChanged()
    }

    fun canDrag(position: Int) = (rows.getOrNull(position) as? TextRow)?.pinned == true

    fun movePin(from: Int, to: Int): List<Int>? {
        if (!canDrag(from) || !canDrag(to) || from == to) return null
        rows.add(to, rows.removeAt(from))
        notifyItemMoved(from, to)
        return rows.filterIsInstance<TextRow>().filter { it.pinned }.map { it.id }
    }

    fun imageRow(position: Int): ImageRow? = rows.getOrNull(position) as? ImageRow

    fun isImage(position: Int) = rows.getOrNull(position) is ImageRow

    fun textEntryAt(position: Int): ClipboardEntry? {
        val row = rows.getOrNull(position) as? TextRow ?: return null
        return text.getEntryAt(row.index)
    }

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int): Int =
        if (rows.getOrNull(position) is ImageRow) TYPE_IMAGE else TYPE_TEXT

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == TYPE_IMAGE) {
            return ImageHolder(CustomGestureView(context).apply {
                styleClipboardCard(theme, entryRadius)
                // The staggered grid subtracts decoration from a fixed item height.
                // Size the child instead, so the outer spacing matches two text rows.
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }
        return text.createViewHolder(parent, text.getItemViewType(0))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = rows.getOrNull(position) ?: return
        if (row is TextRow) {
            @Suppress("UNCHECKED_CAST")
            text.onBindViewHolder(holder as ClipboardAdapter.ViewHolder, row.index)
            return
        }
        bindImage(holder as ImageHolder, row as ImageRow)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        holder.itemView.isSelected = false
        if (holder is ImageHolder) holder.bound = null
        if (holder is ClipboardAdapter.ViewHolder) holder.bound = null
        super.onViewRecycled(holder)
    }

    private fun bindImage(holder: ImageHolder, row: ImageRow) {
        val card = holder.card
        if (holder.bound !== row) card.isSelected = false
        holder.bound = row
        card.removeAllViews()
        card.swipeEnabled = true
        card.addView(ImageView(context).apply {
            setImageBitmap(row.bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = when {
                row.bitmap == null -> context.getString(R.string.i18n_input_clip_image_unavailable)
                row.pinned -> context.getString(R.string.i18n_input_clip_image_pinned_desc)
                else -> context.getString(R.string.i18n_input_clip_image_desc)
            }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ClipboardGrid.imageHeight(context.dp(ClipboardGrid.ROW_DP), 2 * context.dp(ClipboardGrid.INSET_DP))))
        if (row.bitmap == null) {
            card.addView(TextView(context).apply {
                text = context.getString(R.string.i18n_input_clip_image_unavailable)
                gravity = Gravity.CENTER
                themeText(theme) { it.keyTextColor }
            }, FrameLayout.LayoutParams(-1, -1))
        }
        if (row.pinned) {
            card.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_baseline_push_pin_24)
                themeImageTint(theme) { it.altKeyTextColor }
            }, FrameLayout.LayoutParams(context.dp(12), context.dp(12), Gravity.BOTTOM or Gravity.END))
        }
        card.setOnClickListener { if (row.bitmap != null) onImagePaste(row.image) }
        card.setOnLongClickListener {
            if (!card.isAttachedToWindow) return@setOnLongClickListener true
            card.post {
                if (!card.isAttachedToWindow || !card.isShown) return@post
                if (holder.bound !== row || imageRow(holder.bindingAdapterPosition) !== row) return@post
                onImageActions(card, row)
            }
            true
        }
    }

    /** Called by the single [androidx.recyclerview.widget.ItemTouchHelper] of the clipboard list. */
    fun swipe(position: Int) {
        val row = rows.getOrNull(position) ?: return
        if (row is ImageRow) onImageSwiped(row.image, row.pinned)
    }

    fun imageCount() = rows.count { it is ImageRow }

    companion object {
        private const val TYPE_TEXT = 0
        private const val TYPE_IMAGE = 1
    }
}
