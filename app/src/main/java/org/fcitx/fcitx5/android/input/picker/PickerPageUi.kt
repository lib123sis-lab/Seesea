/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.keycustom.KeyDescriptions
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.MissingAssetPolicy
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.input.keyboard.BackspaceKey
import org.fcitx.fcitx5.android.input.keyboard.BackspaceRepeatCurve
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.installDeleteDrag
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.OnGestureListener
import org.fcitx.fcitx5.android.input.keyboard.ImageKeyView
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.CommitAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.SymAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener.Source
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Border
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Variant
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.input.keyboard.KeyTouchBindings
import org.fcitx.fcitx5.android.input.keyboard.TypingPressOrder
import org.fcitx.fcitx5.android.input.keyboard.TextKeyView
import org.fcitx.fcitx5.android.input.popup.EmojiModifier
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.bottomToTopOf
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.topToBottomOf
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent

class PickerPageUi(
    override val ctx: Context,
    theme: Theme,
    private val density: Density,
    bordered: Boolean = false
) : Ui {

    enum class Density(
        val pageSize: Int,
        val columnCount: Int,
        val rowCount: Int,
        val textSize: Float,
        val autoScale: Boolean,
        val showBackspace: Boolean
    ) {
        // symbol: 10/10/8, backspace on bottom right
        High(28, 10, 3, 19f, false, true),

        // emoji: 7/7/6, backspace on bottom right
        Medium(20, 7, 3, 23.7f, false, true),

        // emoticon: 4/4/4, no backspace
        Low(12, 4, 3, 19f, true, false)
    }

    companion object {
        val BackspaceAction = SymAction(KeySym(FcitxKeyMapping.FcitxKey_BackSpace))
        private var popupOnKeyPress by AppPrefs.getInstance().keyboard.popupOnKeyPress
    }

    /** The emoji page honours the settings "Emoji size"; symbol/emoticon keep their tuned sizes. */
    private val emojiPageTextSize: Float? =
        if (density == Density.Medium) AppPrefs.getInstance().symbols.emojiSize.getValue().toFloat()
        else null

    var keyActionListener: KeyActionListener? = null
    var popupActionListener: PopupActionListener? = null
    private val symbolOrder = TypingPressOrder()

    internal fun flushPendingTaps() = symbolOrder.beforeDown(this)

    private fun bindSymbol(view: KeyView, id: String, def: () -> KeyDef) {
        if (density != Density.High) return
        view.typingOrder = symbolOrder
        val key = KeyRef("symbols", id)
        view.applyKeyMode(KeyBindings.handleMode(ctx, key))
        val changes = KeyBindings.forKey(ctx, key)
        if (changes.isEmpty()) return
        view.contentDescription = KeyDescriptions.describe(ctx, key, view.contentDescription, changes)
        KeyTouchBindings(view, def(), changes,
            { keyActionListener?.onKeyAction(it, Source.Keyboard) }, ::onPopupAction, inPager = true
        ).install()
    }

    /** Sticker artwork cannot travel through [CommitAction]; [PickerWindow] hands it to the editor instead. */
    var imageActionListener: ((String) -> Unit)? = null

    private val keyAppearance = Appearance.Text(
        displayText = "",
        textSize = emojiPageTextSize ?: density.textSize,
        variant = Variant.Normal,
        border = if (bordered) Border.On else Border.Off
    )

    private val keyViews = Array(density.pageSize) {
        TextKeyView(ctx, theme, keyAppearance).apply {
            if (density.autoScale) {
                mainText.apply {
                    scaleMode = AutoScaleTextView.Mode.Proportional
                    setPadding(hMargin, vMargin, hMargin, vMargin)
                }
            }
        }
    }

    /**
     * Sticker entries are bitmaps, but [TextKeyView.mainText] is an [AutoScaleTextView] that keeps
     * only the plain string of whatever it is given, so an ImageSpan would never be drawn. Each key
     * therefore gets a real [ImageView] overlay, sized to match a normal emoji glyph.
     */
    private val stickerSide =
        ((emojiPageTextSize ?: density.textSize) * ctx.resources.displayMetrics.scaledDensity * 1.08f).toInt()
            .coerceAtLeast(24)

    private val stickerViews = Array(density.pageSize) {
        ImageView(ctx).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
    }

    init {
        keyViews.forEachIndexed { i, keyView ->
            keyView.addView(
                stickerViews[i],
                FrameLayout.LayoutParams(stickerSide, stickerSide).apply {
                    gravity = Gravity.CENTER
                }
            )
        }
    }

    private val backspaceAppearance = Appearance.Image(
        src = R.drawable.ic_baseline_backspace_24,
        variant = Variant.Alternative,
        border = if (bordered) Border.On else Border.Off,
        viewId = R.id.button_backspace
    )

    private val backspaceKey by lazy {
        val action: (View) -> Unit = {
            keyActionListener?.onKeyAction(BackspaceAction, Source.Keyboard)
        }
        val listener = View.OnClickListener { action.invoke(it) }
        ImageKeyView(ctx, theme, backspaceAppearance).apply {
            setOnClickListener(listener)
            repeatEnabled = true
            onRepeatListener = { view, _ -> action.invoke(view) }
            if (density == Density.High) {
                installDeleteDrag(inPager = true) { keyActionListener?.onKeyAction(it, Source.Keyboard) }
                setOnLongClickListener {
                    keyActionListener?.onKeyAction(KeyAction.UndoLastCommitAction, Source.Keyboard)
                    true
                }
                onRepeatListener = { view, heldMs ->
                    if (BackspaceRepeatCurve.countsWords(heldMs)) {
                        keyActionListener?.onKeyAction(KeyAction.DeleteBackwardWordAction, Source.Keyboard)
                    } else action(view)
                }
                bindSymbol(this, "back") { BackspaceKey() }
            }
        }
    }

    override val root = constraintLayout {
        val columnCount = density.columnCount
        val rowCount = density.rowCount
        val keyWidth = 1f / columnCount
        keyViews.forEachIndexed { i, keyView ->
            val row = i / columnCount
            val column = i % columnCount
            add(keyView, lParams {
                // layout_constraintTop_to
                if (row == 0) {
                    // first row, align top to top of parent
                    topOfParent()
                } else {
                    // not first row, align top to bottom of first view in last row
                    topToBottomOf(keyViews[(row - 1) * columnCount])
                }
                // layout_constraintBottom_to
                if (row == rowCount - 1) {
                    // last row, align bottom to bottom of parent
                    bottomOfParent()
                } else {
                    // not last row, align bottom to top of first view in next row
                    bottomToTopOf(keyViews[(row + 1) * columnCount])
                }
                // layout_constraintLeft_to
                if (column == 0) {
                    // first column, align start to start of parent
                    leftOfParent()
                } else {
                    // not first column, align start to end of last column
                    leftToRightOf(keyViews[i - 1])
                }
                matchConstraintPercentWidth = keyWidth
            })
        }
        if (density.showBackspace) {
            add(backspaceKey, lParams {
                // top to bottom of first view of second-last row
                below(keyViews[(rowCount - 2) * columnCount])
                // bottom/right corner
                bottomOfParent()
                rightOfParent()
                matchConstraintPercentWidth = 0.15f
            })
            keyViews.last().updateLayoutParams<ConstraintLayout.LayoutParams> {
                // align right of last key to left of backspace
                rightToLeftOf(backspaceKey)
            }
            keyViews[(rowCount - 1) * columnCount].updateLayoutParams<ConstraintLayout.LayoutParams> {
                // first key of last row, align its right to the left of its next sibling
                rightToLeftOf(keyViews[(rowCount - 1) * columnCount + 1])
                // pack the entire last row together, towards the backspace
                horizontalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED
            }
        }
        layoutParams = ViewGroup.LayoutParams(matchParent, matchParent)
    }

    /** Renders a sticker entry as artwork and routes taps to the editor hand-off. */
    private fun bindSticker(index: Int, label: String, onItemLongClick: ((String) -> Boolean)?) {
        val key = keyViews[index]
        val sticker = stickerViews[index]
        val path = StickerAssets.assetPath(label)
        key.mainText.text = ""
        key.swipeEnabled = false
        key.onGestureListener = null
        key.setOnClickListener { imageActionListener?.invoke(path) }
        // The recent page deletes pinned stickers through the same long press as text entries.
        key.setOnLongClickListener { onItemLongClick?.invoke(label) ?: true }
        // ViewPager2 recycles pages, so a decode that finishes while this slot shows a different
        // sticker must not overwrite it.
        sticker.tag = path
        val cached = StickerAssets.cached(path, stickerSide)
        if (cached != null) {
            showSticker(key, sticker, cached)
            return
        }
        // Decoding now happens off the main thread; keep the slot non-interactive and empty until
        // the bitmap lands instead of flashing the artwork of the page this view just showed.
        key.isEnabled = false
        sticker.setImageDrawable(null)
        sticker.visibility = View.INVISIBLE
        StickerAssets.bitmapAsync(ctx, path, stickerSide) { bitmap ->
            if (sticker.tag != path) return@bitmapAsync
            if (bitmap == null) showMissingSticker(key, sticker, path) else showSticker(key, sticker, bitmap)
        }
    }

    private fun showSticker(key: TextKeyView, sticker: ImageView, bitmap: Bitmap) {
        key.contentDescription = null
        // [StickerAssets.bitmap] never upscales, so a large font can make the emoji-sized slot
        // bigger than the 96-130px artwork. Cap the slot at the source and let FIT_CENTER
        // centre it, instead of letting the ImageView stretch those pixels.
        val drawSide = minOf(stickerSide, maxOf(bitmap.width, bitmap.height))
        if (sticker.layoutParams.width != drawSide || sticker.layoutParams.height != drawSide) {
            sticker.updateLayoutParams<FrameLayout.LayoutParams> {
                width = drawSide
                height = drawSide
            }
        }
        sticker.setImageBitmap(bitmap)
        sticker.visibility = View.VISIBLE
        key.isEnabled = true
    }

    /**
     * The artwork is bundled, so a missing file means a broken build rather than a user condition.
     * Keep the key recognisable with a "?" instead of a blank hole, disable it, and record the miss
     * once so a diagnostics screen (and logcat) can point at the exact asset.
     */
    private fun showMissingSticker(key: TextKeyView, sticker: ImageView, path: String) {
        sticker.setImageDrawable(null)
        sticker.visibility = View.GONE
        key.mainText.text = "?"
        key.contentDescription = key.context.getString(R.string.i18n_input_emoji_asset_missing)
        key.isEnabled = false
        MissingAssetPolicy.report(MissingAssetPolicy.Kind.STICKER, path)
    }

    private fun onSymbolClick(str: String) {
        keyActionListener?.onKeyAction(CommitAction(str), Source.Keyboard)
    }

    fun setItems(items: List<String>, withSkinTone: Boolean = false,
                 onItemLongClick: ((android.view.View, String) -> Boolean)? = null) {
        symbolOrder.clear()
        keyViews.forEachIndexed { i, keyView ->
            val sticker = stickerViews[i]
            keyView.apply {
                // Recycled pages must not inherit the previous symbol's mode or gestures.
                if (density == Density.High) applyKeyMode(HandleMode.ENABLED)
                if (bindings != null) {
                    bindings = null
                    orderedTap = false
                    doubleTapEnabled = false
                    deferClickForDoubleTap = false
                    onDoubleTapListener = null
                    onPlainTap = null
                }
                if (i >= items.size) {
                    isEnabled = false
                    mainText.text = ""
                    sticker.tag = null
                    sticker.visibility = View.GONE
                    setOnClickListener(null)
                    setOnLongClickListener(null)
                    swipeEnabled = false
                    onGestureListener = null
                } else {
                    isEnabled = true
                    val label = items[i]
                    if (StickerAssets.isImageItem(label)) {
                        bindSticker(i, label) { onItemLongClick?.invoke(keyView, it) ?: true }
                        return@forEachIndexed
                    }
                    // Cancel a decode that may still be running for the sticker this slot held.
                    sticker.tag = null
                    sticker.visibility = View.GONE
                    contentDescription = null
                    val commitString =
                        if (withSkinTone) EmojiModifier.getPreferredTone(label) else label
                    mainText.text = commitString
                    setOnClickListener {
                        onSymbolClick(commitString)
                    }
                    setOnLongClickListener { view ->
                        // Digits keep their native long-press variants on every page.
                        if (!PickerKeyPolicy.isDigit(label) && onItemLongClick?.invoke(view, label) == true) {
                            return@setOnLongClickListener true
                        }
                        view as KeyView
                        if (!popupOnKeyPress) {
                            // in case "popup on keypress" is disabled, popup keyboard need to know
                            // the actual bounds on press. see [^1] as well
                            view.updateBounds()
                        }
                        // TODO: maybe popup keyboard should just accept String as label?
                        onPopupAction(
                            PopupAction.ShowKeyboardAction(
                                view.id,
                                KeyDef.Popup.Keyboard(label),
                                bounds
                            )
                        )
                        false
                    }
                    swipeEnabled = true
                    onGestureListener = OnGestureListener { view, event ->
                        view as KeyView
                        when (event.type) {
                            CustomGestureView.GestureType.Down -> {
                                if (popupOnKeyPress) {
                                    // [^1]: bounds is first calculated in KeyView's onLayout(), it
                                    // not in screen viewport at the time of layout.
                                    // eg. it's inside the next page of ViewPager
                                    // so update bounds when it's pressed
                                    view.updateBounds()
                                    onPopupAction(
                                        PopupAction.PreviewAction(view.id, commitString, view.bounds)
                                    )
                                }
                                false
                            }

                            CustomGestureView.GestureType.Move -> {
                                onPopupChangeFocus(view.id, event.x, event.y)
                            }

                            CustomGestureView.GestureType.Up -> {
                                onPopupTrigger(view.id).also {
                                    onPopupAction(PopupAction.DismissAction(view.id))
                                }
                            }
                            CustomGestureView.GestureType.Cancel -> {
                                onPopupAction(PopupAction.DismissAction(view.id))
                                false
                            }
                        }
                    }
                    if (onItemLongClick == null) bindSymbol(this, label) {
                        KeyDef(keyAppearance, setOf(KeyDef.Behavior.Press(CommitAction(commitString))),
                            arrayOf(KeyDef.Popup.Keyboard(label)))
                    }
                }
            }
        }
    }

    private fun onPopupAction(action: PopupAction) {
        popupActionListener?.onPopupAction(action)
    }

    private fun onPopupChangeFocus(viewId: Int, x: Float, y: Float): Boolean {
        val changeFocusAction = PopupAction.ChangeFocusAction(viewId, x, y)
        popupActionListener?.onPopupAction(changeFocusAction)
        return changeFocusAction.outResult
    }

    private fun onPopupTrigger(viewId: Int): Boolean {
        val triggerAction = PopupAction.TriggerAction(viewId)
        onPopupAction(triggerAction)
        val text = when (val action = triggerAction.outAction) {
            is FcitxKeyAction -> action.act
            is CommitAction -> action.text
            else -> return false
        }
        onSymbolClick(text)
        return true
    }

}
