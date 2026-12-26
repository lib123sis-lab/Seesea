/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.viewpager2.widget.ViewPager2
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.*
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.view
import splitties.views.imageResource

@SuppressLint("ViewConstructor")
class PickerLayout(
    context: Context,
    theme: Theme,
    switchKey: KeyDef,
    showPagination: Boolean = true,
    showEmojiKey: Boolean = false
) : ConstraintLayout(context) {

    class Keyboard(context: Context, theme: Theme, switchKey: KeyDef, showEmojiKey: Boolean = false) : BaseKeyboard(
        context, theme, listOf(
            listOfNotNull(
                LayoutSwitchKey("ABC", TextKeyboard.Name),
                PunctuationKey(","),
                switchKey,
                if (showEmojiKey) ImagePickerSwitchKey(
                    R.drawable.ic_baseline_tag_faces_24, PickerWindow.Key.Emoji
                ) else null,
                SpaceKey(),
                PunctuationKey("."),
                ReturnKey()
            )
        ), if (switchKey is ImageLayoutSwitchKey) "symbols" else null
    ) {

        class PunctuationKey(val symbol: String) : KeyDef(
            Appearance.Text(
                displayText = symbol,
                textSize = 23f,
                percentWidth = 0.1f,
                variant = Appearance.Variant.Alternative
            ),
            setOf(
                Behavior.Press(KeyAction.FcitxKeyAction(symbol))
            )
        )

        val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

        override fun onReturnDrawableUpdate(returnDrawable: Int) {
            `return`.img.imageResource = returnDrawable
        }
    }

    val embeddedKeyboard = Keyboard(context, theme, switchKey, showEmojiKey)

    val pager = view(::ViewPager2) { }

    val tabsUi = PickerTabsUi(context, theme)

    val paginationUi = PickerPaginationUi(context, theme)

    private val symbolPicker = switchKey is ImageLayoutSwitchKey

    /** The swipeable symbol grid and its fixed bottom row have different press queues.
     * Crossing between them ends the old tap sequence before the new key receives DOWN. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (symbolPicker && (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN)) {
            if (event.getY(event.actionIndex) >= embeddedKeyboard.y)
                (pager.adapter as? PickerPagesAdapter)?.flushPendingTaps()
            else embeddedKeyboard.flushPendingTaps()
        }
        return super.dispatchTouchEvent(event)
    }

    init {
        add(pager, lParams {
            topOfParent()
            centerHorizontally()
            above(embeddedKeyboard)
        })
        add(embeddedKeyboard, lParams {
            below(pager)
            centerHorizontally()
            bottomOfParent()
            matchConstraintPercentHeight = 0.25f
        })
        if (showPagination) add(paginationUi.root, lParams(matchConstraints, dp(2)) {
            centerHorizontally()
            below(pager, dp(-1))
        })
    }
}
