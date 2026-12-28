/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.popup

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.imageDrawable
import kotlin.math.floor

class PopupMenuUi(
    override val ctx: Context,
    theme: Theme,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit = {},
    private val items: Array<KeyDef.Popup.Menu.Item>,
    fixedOrder: Boolean = false,
    defaultIndex: Int = 0
) : PopupContainerUi(ctx, theme, outerBounds, triggerBounds, onDismissSelf) {

    private val keySize = ctx.dp(48)

    private val inactiveBackground = InsetDrawable(
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            popupFill(theme) { it.accentKeyBackgroundColor }
        },
        (keySize - ctx.dp(33)) / 2
    )

    private val activeBackground = InsetDrawable(
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            popupFill(theme) { palette -> ColorUtils.compositeColors(
                if (palette is Theme.Runtime && palette.accent != null)
                    ColorUtils.setAlphaComponent(palette.accentKeyTextColor, 34)
                else palette.keyPressHighlightColor,
                palette.accentKeyBackgroundColor
            ) }
        },
        (keySize - ctx.dp(34)) / 2
    )

    private val columnCount = items.size
    private val focusColumn = if (fixedOrder) defaultIndex.coerceIn(0, columnCount - 1)
        else calcInitialFocusedColumn(columnCount, keySize, outerBounds, triggerBounds)
    private val preferredOffset = ((triggerBounds.width() - keySize) / 2) - (keySize * focusColumn)
    override val offsetX = if (fixedOrder) preferredOffset.coerceIn(
        outerBounds.left - triggerBounds.left,
        (outerBounds.right - triggerBounds.left - columnCount * keySize).coerceAtLeast(outerBounds.left - triggerBounds.left)
    ) else preferredOffset
    override val offsetY = ctx.dp(-52)
    private val columnOrder = if (fixedOrder) IntArray(columnCount) { it } else createColumnOrder(columnCount, focusColumn)
    private var focusedIndex = columnOrder[focusColumn]

    private val keyViews = items.map {
        imageView {
            contentDescription = it.label
            background = inactiveBackground
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageDrawable = drawable(it.icon)!!.apply {
                themeTint(theme) {
                    org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeContrast.readableOn(
                        it.accentKeyBackgroundColor, it.accentKeyTextColor
                    )
                }
            }
        }
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = horizontalLayout root@{
        for (i in 0 until columnCount) {
            val view = keyViews[columnOrder[i]]
            add(view, lParams(keySize, keySize))
        }
    }

    private fun markFocus(index: Int) {
        keyViews.getOrNull(index)?.apply {
            background = activeBackground
        }
    }

    private fun markInactive(index: Int) {
        keyViews.getOrNull(index)?.apply {
            background = inactiveBackground
        }
    }

    override fun onChangeFocus(x: Float, y: Float): Boolean {
        var newColumn = floor(x / keySize).toInt()
        if (newColumn < -2 || newColumn > columnCount + 1) {
            onDismissSelf(this)
            return true
        }
        newColumn = limitIndex(newColumn, columnCount)
        val newFocus = columnOrder[newColumn]
        if (newFocus < keyViews.size) {
            markInactive(focusedIndex)
            markFocus(newFocus)
            focusedIndex = newFocus
        }
        return false
    }

    override fun onTrigger() = items.getOrNull(focusedIndex)?.action
}
