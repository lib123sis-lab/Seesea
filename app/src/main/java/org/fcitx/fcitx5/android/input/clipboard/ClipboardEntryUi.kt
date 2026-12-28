/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import splitties.views.setPaddingDp

internal fun CustomGestureView.styleClipboardCard(theme: Theme, radius: Float) {
    theme.bind(this) { view, palette ->
        // Keep the selection above thumbnails and glass without tinting the contents.
        val outline = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.TRANSPARENT)
            setStroke(view.dp(2), ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                intArrayOf(palette.genericActiveBackgroundColor, Color.TRANSPARENT)
            ))
        }
        view.foreground = RippleDrawable(
            ColorStateList.valueOf(palette.keyPressHighlightColor), outline,
            GradientDrawable().apply { cornerRadius = radius; setColor(Color.WHITE) }
        )
        val density = view.resources.displayMetrics.density
        val card = ClipboardCardDrawable(palette, radius, density)
        view.background = if (org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive)
            palette.glassKeySurface(card, radius, density.toInt().coerceAtLeast(1))
        else card
    }
}

class ClipboardEntryUi(override val ctx: Context, private val theme: Theme, radius: Float) : Ui {

    val textView = textView {
        minLines = 1
        maxLines = 4
        textSize = 14f
        setPaddingDp(8, 4, 8, 4)
        ellipsize = TextUtils.TruncateAt.END
        themeText(theme) { it.keyTextColor }
    }

    val pin = imageView {
        imageDrawable = drawable(R.drawable.ic_baseline_push_pin_24)!!.apply {
            themeTint(theme) { it.altKeyTextColor }
            setAlpha(0.3f)
        }
    }

    /**
     * G15「智能粘贴」的副动作标签（打开/拨号/写邮件/地图）。
     *
     * 只在 [ClipboardSmartActions.classify] 命中时显示，放在条目底部左侧的留白带里，
     * 与右下角的置顶图钉互不遮挡；点按回调只做输入法内部能完成的事，见 [setEntry]。
     */
    private val actionLabel = textView {
        textSize = 10f
        setPaddingDp(6, 1, 6, 1)
        isClickable = true
        isFocusable = true
        visibility = View.GONE
        themeText(theme) { it.altKeyTextColor }
    }

    val layout = constraintLayout {
        add(textView, lParams(matchParent, wrapContent) {
            centerVertically()
        })
        add(pin, lParams(dp(12), dp(12)) {
            bottomOfParent(dp(2))
            endOfParent(dp(2))
        })
        add(actionLabel, lParams(wrapContent, wrapContent) {
            bottomOfParent(dp(2))
            startOfParent(dp(8))
        })
    }

    override val root: CustomGestureView = object : CustomGestureView(ctx) {
        private val row = dp(ClipboardGrid.ROW_DP)
        private val gap = dp(ClipboardGrid.INSET_DP) * 2

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) return
            val height = resolveSize(ClipboardGrid.textHeight(measuredHeight, row, gap), heightMeasureSpec)
            if (height != measuredHeight) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            }
        }
    }.apply {
        isClickable = true
        minimumHeight = dp(ClipboardGrid.ROW_DP)
        styleClipboardCard(theme, radius)
        add(layout, lParams(matchParent, matchParent))
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (!org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy.powerSave &&
                    (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled())) {
                    view.alpha = 0.85f
                    view.animate().alpha(1f).setDuration(140L).start()
                }
            }
            override fun onViewDetachedFromWindow(view: View) {
                view.animate().cancel()
                view.alpha = 1f
            }
        })
    }

    /**
     * 绑定一条剪贴板文本。
     *
     * G15-接线：`ClipboardAdapter.onBindViewHolder` 把 [ClipboardSmartActions.classify] 的结果
     * 作为 [suggestion] 传进来，命中时这一行多出一个副动作标签。
     *
     * 标签点击**不做真正的拨号/发邮件/打开浏览器/地图**，只调用 [onSuggestionClick] 走
     * 「把条目内容提交到当前输入框」这条输入法内部路径（并记录动作类型日志）：
     * - IME 的 window context 不是 Activity，启动外部 Activity 必须 NEW_TASK，会把用户带离
     *   输入法，回来时输入框/光标可能已经失效，和「粘贴」这个动作的语义相冲突；
     * - 静默拨打/发邮件属于不可撤销的副作用，输入法不应替用户决定；
     * - G15 的交付边界就是「面板那一行给出对应动作提示」，真正的跳转留给后续显式接线
     *   （长按动作菜单里已有的 OPEN/CALL/MAP Intent 路径不属于本次改动）。
     */
    internal fun setEntry(
        text: String,
        pinned: Boolean,
        suggestion: ClipboardSmartActions.Suggestion? = null,
        onSuggestionClick: (() -> Unit)? = null
    ) {
        textView.text = text
        pin.visibility = if (pinned) View.VISIBLE else View.GONE
        if (suggestion != null && onSuggestionClick != null) {
            actionLabel.text = suggestion.label
            actionLabel.contentDescription = "智能动作：${suggestion.label}"
            actionLabel.visibility = View.VISIBLE
            // 底部留出标签带，避免动作标签压住正文最后一行。
            textView.setPaddingDp(8, 4, 8, 20)
            actionLabel.setOnClickListener { onSuggestionClick() }
        } else {
            actionLabel.text = null
            actionLabel.contentDescription = null
            actionLabel.visibility = View.GONE
            actionLabel.setOnClickListener(null)
            textView.setPaddingDp(8, 4, 8, 4)
        }
    }
}
