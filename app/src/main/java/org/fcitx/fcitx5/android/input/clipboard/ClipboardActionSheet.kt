/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.data.theme.popupFill
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipActionPolicy.ClipAction
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.themeText
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/**
 * Long-press actions for a clipboard entry.
 *
 * A [android.widget.PopupMenu] needs its own window token; inside the IME window that token is
 * frequently rejected, which is why the old menu could swallow its own failure and leave the long
 * press with no visible effect. This sheet is a plain child of the clipboard panel, so it always
 * has a valid window and never has to be re-attached.
 */
class ClipboardActionSheet(override val ctx: Context, private val theme: Theme) : Ui {

    var onPinToggle: ((Boolean) -> Unit)? = null
    var onTranslate: (() -> Unit)? = null
    var onSend: (() -> Unit)? = null
    var onSelect: (() -> Unit)? = null
    var onDelete: (() -> Unit)? = null

    /** 内容动作（打开/拨打/地图）的点击出口；动作本身由 [ClipAction] 判定后传入。 */
    var onContentAction: ((ClipAction) -> Unit)? = null

    private var pinned = false

    private val title = TextView(ctx).apply {
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        textSize = 13f
        setPadding(dp(16), dp(12), dp(16), dp(4))
        themeText(theme) { it.candidateCommentColor }
    }

    private val pinButton = actionButton()
    private val sendButton = actionButton()
    private val deleteButton = actionButton()

    /** 内容动作行：只在 ClipActionPolicy.actionsFor 给出动作时才出现，按钮按动作动态重建。 */
    private val contentRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        visibility = View.GONE
    }

    private fun actionButton() = TextView(ctx).apply {
        gravity = Gravity.CENTER
        textSize = 15f
        isClickable = true
        isFocusable = true
        setPadding(dp(4), dp(14), dp(4), dp(14))
        themeText(theme) { it.popupTextColor }
    }

    private val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            popupFill(theme) { it.popupBackgroundColor }
        }
        isClickable = true
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton().apply {
                setText(R.string.clip_batch)
                setOnClickListener {
                    hide()
                    onSelect?.invoke()
                }
            })
        }, LinearLayout.LayoutParams(-1, -2))
        addView(contentRow, LinearLayout.LayoutParams(-1, -2))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pinButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton().apply {
                setText(R.string.hy_translate)
                setOnClickListener {
                    hide()
                    onTranslate?.invoke()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(sendButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(deleteButton, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
    }

    override val root = FrameLayout(ctx).apply {
        visibility = View.GONE
        isClickable = true
        addView(View(ctx).apply {
            setBackgroundColor(0x66000000)
            isClickable = true
            setOnClickListener { hide() }
        }, FrameLayout.LayoutParams(-1, -1))
        addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
            bottomMargin = dp(12)
        })
    }

    init {
        pinButton.setOnClickListener {
            hide()
            onPinToggle?.invoke(!pinned)
        }
        sendButton.apply {
            setText(R.string.clipboard_sync_share_send)
            contentDescription = ctx.getString(R.string.i18n_input_clip_send_paired)
            setOnClickListener {
                hide()
                onSend?.invoke()
            }
        }
        deleteButton.apply {
            text = ctx.getString(R.string.delete)
            setOnClickListener {
                hide()
                onDelete?.invoke()
            }
        }
    }

    fun show(preview: CharSequence, pinned: Boolean, actions: List<ClipAction> = emptyList()) {
        this.pinned = pinned
        pinButton.text = ctx.getString(if (pinned) R.string.unpin else R.string.pin)
        title.text = preview
        bindContentActions(actions)
        root.visibility = View.VISIBLE
        root.bringToFront()
    }

    /**
     * 按判定结果重建内容动作按钮。空列表时整行隐藏，菜单与改动前完全一致；
     * 有动作时每个动作一个等宽按钮，点击先收起菜单再交给调用方发 Intent。
     */
    private fun bindContentActions(actions: List<ClipAction>) {
        contentRow.removeAllViews()
        if (actions.isEmpty()) {
            contentRow.visibility = View.GONE
            return
        }
        for (action in actions) {
            val labelRes = when (action) {
                ClipAction.OPEN -> R.string.i18n_input_clip_action_open
                ClipAction.CALL -> R.string.i18n_input_clip_action_call
                ClipAction.MAP -> R.string.i18n_input_clip_action_map
                ClipAction.COPY -> R.string.i18n_input_clip_copy
            }
            val button = actionButton().apply {
                text = ctx.getString(labelRes)
                setOnClickListener {
                    hide()
                    onContentAction?.invoke(action)
                }
            }
            contentRow.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        contentRow.visibility = View.VISIBLE
    }

    fun hide() {
        root.visibility = View.GONE
    }

    val isVisible: Boolean get() = root.visibility == View.VISIBLE
}
