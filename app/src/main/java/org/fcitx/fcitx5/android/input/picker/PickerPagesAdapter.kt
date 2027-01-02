/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import android.text.TextPaint
import android.view.ViewGroup
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateWordPopup
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.RecentlyUsed
import org.fcitx.fcitx5.android.data.emoji.RecentEmoji
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.popup.PopupActionListener

class PickerPagesAdapter(
    val theme: Theme,
    private val keyActionListener: KeyActionListener,
    private val popupActionListener: PopupActionListener,
    private val rawData: List<Pair<PickerData.Category, Array<String>>>,
    private val density: PickerPageUi.Density,
    recentlyUsedFileName: String,
    private val bordered: Boolean = false,
    private val picker: PickerWindow.Key
) : RecyclerView.Adapter<PickerPagesAdapter.ViewHolder>() {

    private val isEmoji = picker == PickerWindow.Key.Emoji
    private val symbolPages = mutableSetOf<PickerPageUi>()

    /** Committing a shortcut may detach the picker, so iterate a snapshot. */
    internal fun flushPendingTaps() {
        symbolPages.toList().forEach { it.flushPendingTaps() }
    }

    class ViewHolder(val ui: PickerPageUi) : RecyclerView.ViewHolder(ui.root)

    /** Set by [PickerWindow]; sticker taps need the editor hand-off instead of a text commit. */
    var imageActionListener: ((String) -> Unit)? = null

    /**
     * list<`Category` to `[start, end]`>, starting with empty "RecentlyUsed" category
     */
    private val categories: MutableList<Pair<PickerData.Category, IntRange>> = mutableListOf(
        PickerData.RecentlyUsedCategory to IntRange(0, 0)
    )

    /**
     * list<page of symbols>, starting with empty "RecentlyUsed" page
     */
    private val pages: MutableList<List<String>> = mutableListOf(listOf())

    private fun buildCategories(
        data: List<Pair<PickerData.Category, Array<String>>>,
        knowGraphOnly: Boolean = false
    ) {
        val textPaint = if (knowGraphOnly) TextPaint() else null
        data.forEach { (cat, arr) ->
            val chunks = PickerCategoryPaging.pages(arr.toList(), density.pageSize,
                textPaint != null && cat.filterUnsupportedGlyphs) {
                // Sticker entries are bitmaps, so the font always "supports" them.
                StickerAssets.isImageItem(it) || (textPaint?.hasGlyph(it) ?: true)
            }
            categories.add(cat to IntRange(pages.size, pages.size + chunks.size - 1))
            pages.addAll(chunks)
        }
    }

    init {
        buildCategories(rawData, knowGraphOnly = isEmoji)
    }

    private val recentlyUsed = RecentlyUsed(recentlyUsedFileName, density.pageSize)

    init {
        // Emoji picker only: keep the requested dog heads at the head of the recent page.
        if (isEmoji) recentlyUsed.seedPinned(PickerData.PinnedRecentEmoji)
    }

    /**
     * Long pressing a sticker pins it to the head of the recent page, or releases it again. The
     * recent page itself keeps long press for removal, which is how a released entry disappears.
     */
    private fun toggleStickerPin(ui: PickerPageUi, item: String): Boolean {
        if (!StickerAssets.isImageItem(item)) return false
        val nowPinned = recentlyUsed.togglePin(item)
        Toast.makeText(
            ui.root.context,
            if (nowPinned) "已固定到最近表情最前面" else "已取消固定",
            Toast.LENGTH_SHORT
        ).show()
        ui.root.post { notifyItemChanged(0) }
        return true
    }

    private fun showRecentPage(ui: PickerPageUi) {
        // Manual symbol keys are not word candidates, including the recent tab.
        if (picker == PickerWindow.Key.Symbol) {
            ui.setItems(recentlyUsed.items)
            return
        }
        val recent = visibleItems(recentlyUsed.items)
        val ordered = if (!isEmoji) recent else {
            val rank = RecentEmoji.usageOrdered(ui.root.context).withIndex().associate { it.value to it.index }
            // Keep pinned and sticker slots stable while ranking the remaining emoji.
            val ranked = recent.filter { !recentlyUsed.isPinned(it) && it in rank }
                .sortedBy { rank.getValue(it) }.iterator()
            recent.map { if (!recentlyUsed.isPinned(it) && it in rank) ranked.next() else it }
        }
        ui.setItems(ordered, withSkinTone = false) { anchor, text ->
            if (StickerAssets.isImageItem(text)) {
                recentlyUsed.remove(text)
                showRecentPage(ui)
            } else {
                showWordActions(anchor, text)
            }
            true
        }
    }

    // Only explicit dismissals apply in the manual picker. Turning suggestions off
    // should never disable typing emoji or punctuation directly.
    private fun visibleItems(items: List<String>): List<String> {
        val hidden = HiddenCandidates.all().toHashSet()
        return PickerKeyPolicy.visible(items, hidden)
    }

    private fun showWordActions(anchor: android.view.View, text: String) {
        if (PickerKeyPolicy.isDigit(text) || !anchor.isAttachedToWindow) return
        CandidateWordPopup.create(anchor, theme, canPin = true) { first ->
            if (first) {
                recentlyUsed.pinFirst(text)
                notifyItemChanged(0)
            } else {
                HiddenCandidates.hide(text)
                recentlyUsed.remove(text)
                if (isEmoji && RecentEmoji.looksLikeEmoji(text)) RecentEmoji.remove(anchor.context, text)
                notifyItemRangeChanged(0, itemCount)
            }
        }.showAsDropDown(anchor)
    }

    fun insertRecent(text: String) {
        if (PickerKeyPolicy.isDigit(text)) return
        recentlyUsed.insert(text)
        notifyItemChanged(0)
    }

    /**
     * A sticker the user just shared is also a sticker they are likely to send again, so it is
     * recorded on the same recent page as text emoji. The page holds image items already; only the
     * insertion path was missing.
     */
    fun insertRecentImage(assetPath: String) {
        recentlyUsed.insert(PickerData.imageItem(assetPath))
        StickerRecentStore.record(assetPath)
        // While searching, the visible page is the result page; refreshing it here would fight
        // with the query, so the strip is refreshed by the window instead.
        notifyItemChanged(0)
    }

    fun getCategoryList(): List<PickerData.Category> {
        return categories.map { it.first }
    }

    fun getCategoryIndexOfPage(page: Int): Int {
        return categories.indexOfFirst { page in it.second }
    }

    fun getCategoryRangeOfPage(page: Int): IntRange {
        return categories.find { page in it.second }?.second ?: IntRange(0, 0)
    }

    fun getRangeOfCategoryIndex(cat: Int): IntRange {
        return categories[cat].second
    }

    override fun getItemCount() = pages.size

    // Each page constructs its key faces and sticker bounds once. Never reuse a
    // holder built for another emoji size after returning from settings.
    override fun getItemViewType(position: Int): Int =
        if (isEmoji) AppPrefs.getInstance().symbols.emojiSize.getValue() else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return ViewHolder(PickerPageUi(parent.context, theme, density, bordered).apply {
            imageActionListener = this@PickerPagesAdapter.imageActionListener
        })
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        if (position == 0) {
            holder.ui.popupActionListener = popupActionListener.takeIf { picker == PickerWindow.Key.Symbol }
            showRecentPage(holder.ui)
        } else {
            holder.ui.popupActionListener = popupActionListener
            if (picker == PickerWindow.Key.Symbol) {
                // Preserve the complete fixed layout despite old hide records. No word
                // action listener: native key previews and long-press variants still work.
                holder.ui.setItems(pages[position])
                return
            }
            holder.ui.setItems(visibleItems(pages[position]), isEmoji) { anchor, item ->
                if (StickerAssets.isImageItem(item)) toggleStickerPin(holder.ui, item)
                else if (isEmoji && org.fcitx.fcitx5.android.input.popup.EmojiModifier.produceSkinTones(item) != null) {
                    // Keep direct long-press tone selection. The recent page has the ordering actions.
                    false
                } else {
                    showWordActions(anchor, item)
                    true
                }
            }
        }
    }

    override fun onViewAttachedToWindow(holder: ViewHolder) {
        if (picker == PickerWindow.Key.Symbol) symbolPages.add(holder.ui)
        holder.ui.keyActionListener = keyActionListener
        holder.ui.imageActionListener = imageActionListener
        if (holder.bindingAdapterPosition == 0) {
            // Manual symbols retain their own long-press choices on the recent page as well.
            holder.ui.popupActionListener = popupActionListener.takeIf { picker == PickerWindow.Key.Symbol }
            showRecentPage(holder.ui)
        } else {
            holder.ui.popupActionListener = popupActionListener
        }
    }

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        symbolPages.remove(holder.ui)
        holder.ui.keyActionListener = null
        holder.ui.imageActionListener = null
        holder.ui.popupActionListener = null
    }
}
