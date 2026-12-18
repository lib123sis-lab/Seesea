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
import org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.themeImageTint
import org.fcitx.fcitx5.android.data.theme.themeText
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import splitties.dimensions.dp

/**
 * Clipboard images rendered as ordinary cards of the clipboard list.
 *
 * They used to live in a separate strip above the text cards, which made the panel look like two
 * unrelated lists: pinned images never scrolled with their text neighbours and the strip kept a
 * fixed height even when empty. Each card now spans the full width of the grid and participates in
 * the same scroll, swipe and long-press gestures as the text cards.
 */
class ClipboardImageAdapter(
    private val context: android.content.Context,
    private val theme: Theme,
    private val radius: Float,
    private val cardHeightDp: Int,
    private val edgeMarginDp: Int,
    private val onPaste: (SyncImages.Cached) -> Unit,
    private val onActions: (View, SyncImages.Cached, Boolean) -> Unit,
    private val onSwiped: (SyncImages.Cached, Boolean) -> Unit,
) : RecyclerView.Adapter<ClipboardImageAdapter.Holder>() {

    class Holder(val card: CustomGestureView) : RecyclerView.ViewHolder(card)

    data class Row(val image: SyncImages.Cached, val pinned: Boolean, val bitmap: Bitmap?)

    private val rows = ArrayList<Row>()

    @Suppress("NotifyDataSetChanged")
    fun submit(next: List<Row>) {
        rows.clear()
        rows.addAll(next)
        notifyDataSetChanged()
    }

    fun rowAt(position: Int): Row? = rows.getOrNull(position)

    fun removeAt(position: Int) {
        if (position !in rows.indices) return
        rows.removeAt(position)
        notifyItemRemoved(position)
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(CustomGestureView(context).apply {
            setPadding(0, 0, 0, 0)
            layoutParams = RecyclerView.LayoutParams(-1, context.dp(cardHeightDp))
        })

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows.getOrNull(position) ?: return
        val card = holder.card
        card.removeAllViews()
        card.swipeEnabled = true
        card.layoutParams = RecyclerView.LayoutParams(-1, context.dp(cardHeightDp)).apply {
            setMargins(context.dp(edgeMarginDp), context.dp(edgeMarginDp), context.dp(edgeMarginDp), context.dp(edgeMarginDp))
        }
        val imageView = ImageView(context).apply {
            setImageBitmap(row.bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = when {
                row.bitmap == null -> context.getString(R.string.i18n_input_clip_image_unavailable)
                row.pinned -> context.getString(R.string.i18n_input_clip_image_pinned_desc)
                else -> context.getString(R.string.i18n_input_clip_image_desc)
            }
        }
        card.addView(imageView, FrameLayout.LayoutParams(-1, -1))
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
        card.setOnClickListener { if (row.bitmap != null) onPaste(row.image) }
        card.setOnLongClickListener {
            if (!card.isAttachedToWindow) return@setOnLongClickListener true
            card.post {
                if (!card.isAttachedToWindow || !card.isShown) return@post
                onActions(card, row.image, row.pinned)
            }
            true
        }
    }

    /** Called by the single [androidx.recyclerview.widget.ItemTouchHelper] of the clipboard list. */
    fun swipe(position: Int) {
        val row = rows.getOrNull(position) ?: return
        onSwiped(row.image, row.pinned)
    }
}
