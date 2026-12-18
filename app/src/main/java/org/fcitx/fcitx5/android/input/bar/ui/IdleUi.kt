/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui

import org.fcitx.fcitx5.android.data.theme.barInk
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.bar.ToolbarPageAnimator
import org.fcitx.fcitx5.android.input.bar.ui.idle.ButtonsBarUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.ClipboardSuggestionUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.InlineSuggestionsUi
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.utils.borderlessRippleDrawable
import org.fcitx.fcitx5.android.utils.circlePressHighlightDrawable
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber

class IdleUi(
    override val ctx: Context,
    private val theme: Theme,
    private val popup: PopupComponent,
    private val commonKeyActionListener: CommonKeyActionListener
) : Ui {

    enum class State {
        Empty, Toolbar, Clipboard, NumberRow, InlineSuggestion, Emoji
    }

    var currentState = State.Empty
        private set

    val hideKeyboardButton = ToolButton(ctx, R.drawable.ic_baseline_expand_more_24, theme)

    // Large-screen fallback when Android does not expose the floating host app bounds.
    val smallKeyboardButton = ToolButton(ctx, R.drawable.ic_baseline_keyboard_24, theme).apply {
        contentDescription = ctx.getString(R.string.i18n_input_small_keyboard_desc)
        visibility = if (ctx.resources.configuration.smallestScreenWidthDp >= 600) View.VISIBLE else View.GONE
    }

    fun markSmallKeyboard(enabled: Boolean) {
        smallKeyboardButton.isActivated = enabled
        smallKeyboardButton.alpha = if (enabled) 1f else .72f
        smallKeyboardButton.contentDescription = ctx.getString(
            if (enabled) R.string.i18n_input_small_keyboard_restore
            else R.string.i18n_input_small_keyboard_compact
        )
    }

    private val emptyBar = FrameLayout(ctx)

    val buttonsUi = ButtonsBarUi(ctx, theme)

    /**
     * 「返回候选 <」：输入态点候选栏左三点后，工具栏原位显示，最左给一个回退入口；
     * 有未上屏拼音时保留它在原位，点它或继续按字母都会回到候选栏。
     */
    val returnToCandidatesButton = TextView(ctx).apply {
        gravity = Gravity.CENTER
        textSize = 22f
        text = "‹"
        isClickable = true
        isFocusable = true
        isSingleLine = true
        contentDescription = ctx.getString(R.string.i18n_m2_bar_return_candidates)
        background = if (ToolButton.disableAnimation) {
            circlePressHighlightDrawable(theme.keyPressHighlightColor)
        } else {
            borderlessRippleDrawable(theme.keyPressHighlightColor, ctx.dp(20))
        }
        setTextColor(theme.barInk)
        theme.bind(this) { view, palette ->
            view.background = if (ToolButton.disableAnimation) {
                circlePressHighlightDrawable(palette.keyPressHighlightColor)
            } else {
                borderlessRippleDrawable(palette.keyPressHighlightColor, ctx.dp(20))
            }
            view.setTextColor(palette.barInk)
        }
        visibility = View.GONE
    }

    init {
        buttonsUi.leading = returnToCandidatesButton
    }

    /** 由 KawaiiBarComponent 在「候选栏原位工具栏」进出时调用。 */
    fun showReturnToCandidates(show: Boolean) {
        val target = if (show) View.VISIBLE else View.GONE
        if (returnToCandidatesButton.visibility == target) return
        returnToCandidatesButton.visibility = target
        buttonsUi.rebuild()
    }

    val clipboardUi = ClipboardSuggestionUi(ctx, theme)

    val numberRow = NumberRow(ctx, theme).apply {
        visibility = View.GONE
    }

    val inlineSuggestionsBar = InlineSuggestionsUi(ctx)

    val emojiSuggestionButton = com.google.android.material.button.MaterialButton(
        org.fcitx.fcitx5.android.ui.common.materialThemedContext(ctx, theme)).apply {
        minWidth = 0; minimumHeight = dp(48); cornerRadius = dp(16)
        textSize = 24f
        theme.bind(this) { button, palette ->
            button.setTextColor(palette.barInk)
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(palette.barColor)
            button.rippleColor = android.content.res.ColorStateList.valueOf(palette.keyPressHighlightColor)
        }
    }

    private val animator = ToolbarPageAnimator(ctx).apply {
        add(emptyBar, lParams(matchParent, matchParent))
        // The translation language rail and speaker take precedence over tool width.
        add(object : android.widget.HorizontalScrollView(ctx) {
            override fun shouldDelayChildPressedState() = buttonsUi.translating
        }.apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(buttonsUi.root, FrameLayout.LayoutParams(matchParent, matchParent))
        }, lParams(matchParent, matchParent))
        add(clipboardUi.root, lParams(matchParent, matchParent))
        add(inlineSuggestionsBar.root, lParams(matchParent, matchParent))
        add(emojiSuggestionButton, lParams(matchParent, matchParent))
    }

    internal val speaker = android.widget.ImageButton(ctx).apply {
        id = View.generateViewId()
        background = null
        visibility = View.GONE
        isFocusable = false
    }

    override val root = constraintLayout {
        val size = dp(KawaiiBarComponent.HEIGHT)
        add(hideKeyboardButton, lParams(size, size) {
            endOfParent()
            centerVertically()
        })
        add(smallKeyboardButton, lParams(size, size) {
            before(hideKeyboardButton)
            centerVertically()
        })
        add(speaker, lParams(size, size) {
            before(smallKeyboardButton)
            centerVertically()
        })
        add(animator, lParams(matchConstraints, matchParent) {
            startOfParent()
            before(speaker)
            centerVertically()
        })
        add(numberRow, lParams(matchParent, matchParent))
    }

    fun setHideKeyboardIsVoiceInput(isVoiceInput: Boolean, callback: View.OnClickListener) {
        if (isVoiceInput) {
            hideKeyboardButton.setIcon(R.drawable.ic_baseline_keyboard_voice_24)
            hideKeyboardButton.contentDescription = ctx.getString(R.string.switch_to_voice_input)
        } else {
            hideKeyboardButton.setIcon(R.drawable.ic_baseline_expand_more_24)
            hideKeyboardButton.contentDescription = ctx.getString(R.string.hide_keyboard)
        }
        hideKeyboardButton.setOnClickListener(callback)
    }

    fun updateState(state: State) {
        if (state == State.Toolbar) buttonsUi.rebuild()
        Timber.d("Switch idle ui to $state")
        when (state) {
            State.Empty -> animator.displayedChild = 0
            State.Toolbar -> animator.displayedChild = 1
            State.Clipboard -> animator.displayedChild = 2
            State.NumberRow -> {}
            State.InlineSuggestion -> animator.displayedChild = 3
            State.Emoji -> animator.displayedChild = 4
        }
        if (state == State.NumberRow) {
            hideKeyboardButton.visibility = View.GONE
            smallKeyboardButton.visibility = View.GONE
            animator.visibility = View.GONE
            numberRow.visibility = View.VISIBLE
            numberRow.keyActionListener = commonKeyActionListener.listener
            numberRow.popupActionListener = popup.listener
        } else {
            hideKeyboardButton.visibility = View.VISIBLE
            smallKeyboardButton.visibility = if (ctx.resources.configuration.smallestScreenWidthDp >= 600) View.VISIBLE else View.GONE
            animator.visibility = View.VISIBLE
            numberRow.visibility = View.GONE
            numberRow.keyActionListener = null
            numberRow.popupActionListener = null
            popup.dismissAll()
        }
        currentState = state
    }
}
