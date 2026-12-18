/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui.idle

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.text.TextUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.input.inline.InlineSuggestionPolicy
import org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.after
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalMargin
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable

class ClipboardSuggestionUi(override val ctx: Context, private val theme: Theme) : Ui {

    private val icon = imageView {
        imageDrawable = drawable(R.drawable.ic_clipboard)!!.apply {
            themeTint(theme) { it.barInk }
        }
    }

    val text = textView {
        isSingleLine = true
        maxWidth = dp(120)
        ellipsize = TextUtils.TruncateAt.END
        themeText(theme) { it.barInk }
    }

    private val layout = constraintLayout {
        val spacing = dp(4)
        add(icon, lParams(dp(20), dp(20)) {
            startOfParent(spacing)
            before(text)
            centerVertically()
        })
        add(text, lParams(wrapContent, wrapContent) {
            after(icon, spacing)
            endOfParent(spacing)
            centerVertically()
        })
    }

    val suggestionView = CustomGestureView(ctx).apply {
        add(layout, lParams(wrapContent, matchParent))
        theme.bind(this) { view, palette -> view.background = rippleDrawable(palette.keyPressHighlightColor) }
    }

    var codeToSend: String? = null
    val fillCodeButton = textView {
        text = ctx.getString(R.string.i18n_m2_bar_fill_code)
        contentDescription = ctx.getString(R.string.i18n_m2_bar_fill_code_desc)
        gravity = android.view.Gravity.CENTER
        textSize = 12f
        maxLines = 2
        isClickable = true
        isFocusable = true
        visibility = android.view.View.GONE
        themeText(theme) { it.barInk }
        theme.bind(this) { view, palette -> view.background = rippleDrawable(palette.keyPressHighlightColor) }
    }
    val sendCodeButton = imageView {
        imageDrawable=drawable(R.drawable.ic_baseline_send_24)!!.apply { themeTint(theme) { it.barInk } }
        contentDescription=ctx.getString(R.string.i18n_m2_bar_send_code_desc)
        setPadding(dp(12),dp(12),dp(12),dp(12))
        minimumWidth=dp(DesignTokens.Size.touchTarget);minimumHeight=dp(DesignTokens.Size.touchTarget);isFocusable=true
        visibility=android.view.View.GONE
        theme.bind(this) { view,palette -> view.background=rippleDrawable(palette.keyPressHighlightColor) }
    }
    override val root = android.widget.LinearLayout(ctx).apply {
        orientation=android.widget.LinearLayout.HORIZONTAL
        gravity=android.view.Gravity.CENTER
        addView(suggestionView,android.widget.LinearLayout.LayoutParams(0,matchParent,1f).apply { topMargin=dp(4);bottomMargin=dp(4) })
        addView(fillCodeButton,android.widget.LinearLayout.LayoutParams(dp(DesignTokens.Size.touchTarget),matchParent))
        addView(sendCodeButton,android.widget.LinearLayout.LayoutParams(dp(DesignTokens.Size.touchTarget),matchParent))
    }

    internal fun showSuggestion(value: String, masked: Boolean = false) {
        codeToSend = VerificationCode.extract(value)
        fillCodeButton.visibility = if (VerificationCode.extractForLocalFill(value) != null)
            android.view.View.VISIBLE else android.view.View.GONE
        sendCodeButton.visibility = android.view.View.VISIBLE
        // LocalSend sends the whole copied message even when a code was recognized.
        sendCodeButton.contentDescription = ctx.getString(R.string.i18n_m2_bar_send_clipboard_desc)
        sendCodeButton.isEnabled = true
        text.text = if (masked) "••••••" else InlineSuggestionPolicy.label(value)
        text.contentDescription = if (masked) text.text else InlineSuggestionPolicy.snippet(value)
    }

    internal fun clearSuggestion() {
        codeToSend = null
        fillCodeButton.visibility = android.view.View.GONE
        text.text = ""
        text.contentDescription = null
        sendCodeButton.visibility = android.view.View.GONE
    }

    internal fun bindSuggestionActions(onClick: () -> Unit, onLongClick: () -> Unit) {
        suggestionView.setOnClickListener { onClick() }
        suggestionView.setOnLongClickListener { onLongClick(); true }
    }
}
