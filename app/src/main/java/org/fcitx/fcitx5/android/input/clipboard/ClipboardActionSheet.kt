/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipActionPolicy.ClipAction
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.popupFill
import org.fcitx.fcitx5.android.data.theme.themeText
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/** One child of the IME window for both kinds of clipboard card. */
class ClipboardActionSheet(override val ctx: Context, private val theme: Theme) : Ui {
    sealed interface Preview {
        class Text(
            val label: CharSequence,
            val actions: List<ClipAction>,
            val onSelect: () -> Unit,
            val onTranslate: () -> Unit,
            val onContentAction: (ClipAction) -> Unit
        ) : Preview

        class Image(val anchor: View, val thumbnail: Bitmap?, val onCopy: () -> Unit) : Preview
    }

    private var imageAnchor: View? = null
    private val thumbnail = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }
    private val title = TextView(ctx).apply {
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        textSize = 13f
        setPadding(dp(16), dp(12), dp(16), dp(4))
        themeText(theme) { it.candidateCommentColor }
    }

    private val selectButton = actionButton().apply { setText(R.string.clip_batch) }
    private val pinButton = actionButton()
    private val secondaryButton = actionButton()
    private val sendButton = actionButton().apply {
        setText(R.string.clipboard_sync_share_send)
        contentDescription = ctx.getString(R.string.i18n_input_clip_send_paired)
    }
    private val deleteButton = actionButton().apply { setText(R.string.delete) }
    private val contentRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        visibility = View.GONE
    }

    private fun actionButton() = TextView(ctx).apply {
        gravity = Gravity.CENTER
        textSize = 15f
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
            addView(thumbnail, LinearLayout.LayoutParams(dp(52), dp(52)).apply {
                marginStart = dp(16)
                topMargin = dp(8)
            })
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(selectButton)
        }, LinearLayout.LayoutParams(-1, -2))
        addView(contentRow, LinearLayout.LayoutParams(-1, -2))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            for (button in listOf(pinButton, secondaryButton, sendButton, deleteButton)) {
                addView(button, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
    }

    override val root = FrameLayout(ctx).apply {
        visibility = View.GONE
        isClickable = true
        addView(View(ctx).apply {
            setBackgroundColor(0x66000000)
            setOnClickListener { hide() }
        }, FrameLayout.LayoutParams(-1, -1))
        addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
            bottomMargin = dp(12)
        })
    }

    private fun TextView.bindAction(action: () -> Unit) {
        visibility = View.VISIBLE
        setOnClickListener {
            hide()
            action()
        }
    }

    fun show(preview: Preview, pinned: Boolean, onPinToggle: (Boolean) -> Unit,
             onSend: () -> Unit, onDelete: () -> Unit) {
        hide()
        val usable = preview !is Preview.Image || preview.thumbnail != null
        if (usable || pinned) {
            pinButton.setText(if (pinned) R.string.unpin else R.string.pin)
            pinButton.bindAction { onPinToggle(!pinned) }
        }
        if (usable) sendButton.bindAction(onSend)
        deleteButton.bindAction(onDelete)
        when (preview) {
            is Preview.Text -> {
                title.text = preview.label
                selectButton.bindAction(preview.onSelect)
                secondaryButton.setText(R.string.hy_translate)
                secondaryButton.bindAction(preview.onTranslate)
                bindContentActions(preview)
            }
            is Preview.Image -> {
                imageAnchor = preview.anchor
                preview.anchor.isSelected = true
                title.setText(if (usable) R.string.i18n_input_clip_image else R.string.i18n_input_clip_image_unavailable)
                if (usable) {
                    thumbnail.setImageBitmap(preview.thumbnail)
                    thumbnail.visibility = View.VISIBLE
                    secondaryButton.setText(R.string.i18n_input_clip_copy)
                    secondaryButton.bindAction(preview.onCopy)
                }
            }
        }
        root.visibility = View.VISIBLE
        root.bringToFront()
    }

    private fun bindContentActions(preview: Preview.Text) {
        if (preview.actions.isEmpty()) return
        for (action in preview.actions) {
            val labelRes = when (action) {
                ClipAction.OPEN -> R.string.i18n_input_clip_action_open
                ClipAction.CALL -> R.string.i18n_input_clip_action_call
                ClipAction.MAP -> R.string.i18n_input_clip_action_map
                ClipAction.COPY -> R.string.i18n_input_clip_copy
            }
            val button = actionButton().apply {
                setText(labelRes)
                bindAction { preview.onContentAction(action) }
            }
            contentRow.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        contentRow.visibility = View.VISIBLE
    }

    fun hideImage() {
        if (imageAnchor != null) hide()
    }

    fun hide() {
        root.visibility = View.GONE
        imageAnchor?.isSelected = false
        imageAnchor = null
        // The list owns the bitmap. Release the sheet's reference without recycling it.
        thumbnail.setImageDrawable(null)
        thumbnail.visibility = View.GONE
        title.text = null
        for (button in listOf(selectButton, pinButton, secondaryButton, sendButton, deleteButton)) {
            button.setOnClickListener(null)
            button.visibility = View.GONE
        }
        for (index in 0 until contentRow.childCount) {
            contentRow.getChildAt(index).setOnClickListener(null)
        }
        contentRow.removeAllViews()
        contentRow.visibility = View.GONE
    }

    val isVisible: Boolean get() = root.visibility == View.VISIBLE
}
