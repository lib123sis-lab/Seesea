// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import java.util.function.Consumer

/** Selection is reversible. Only tapping the preview or resuming input accepts it. */
internal class DictationChoices(
    context: Context, source: String, proposal: String,
    private val preview: (String) -> Unit,
    private val accept: Consumer<String>
) : LinearLayout(context) {
    private fun px(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private val texts = arrayOf(source, proposal)
    private val body = TextView(context).apply {
        textSize = 17f
        text = proposal
        setPadding(px(8), px(4), px(8), px(4))
    }
    private val scroll = ScrollView(context).apply { addView(body) }
    private val bar = LinearLayout(context).apply { setPadding(px(3),px(3),px(3),px(3)) }
    private var selected = 1
    private var closed = false
    private var repaint: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        setPadding(px(10), 0, px(10), px(4))
        addView(scroll, LayoutParams(-1, 0, 1f))
        InputFeedbacks.bindPressHaptic(body)
        body.setOnClickListener {
            if (!closed) {
                closed = true
                accept.accept(texts[selected])
            }
        }
        intArrayOf(R.string.voice_choice_original, R.string.voice_choice_revision).forEachIndexed { index, label ->
            bar.addView(TextView(context).apply {
                setText(label)
                textSize = 15f
                gravity = Gravity.CENTER
                isSelected = index == selected
                InputFeedbacks.bindPressHaptic(this)
                setOnClickListener {
                    if (closed || index == selected) return@setOnClickListener
                    selected = index
                    body.text = texts[index]
                    scroll.scrollTo(0, 0)
                    repaint?.invoke()
                    preview(texts[index])
                }
            }, LayoutParams(0, -1, 1f))
        }
        addView(bar, LayoutParams(-1, px(48)))
    }

    fun dismiss() {
        closed = true
        repaint = null
    }

    fun colors(ink: Int, accent: Int, onAccent: Int, surface: Int) {
        fun pill(color: Int) = GradientDrawable().apply {
            cornerRadius = px(32).toFloat()
            setColor(color)
        }
        body.setTextColor(ink)
        bar.background = pill(ColorUtils.blendARGB(surface, accent, .12f))
        repaint = {
            for (index in texts.indices) (bar.getChildAt(index) as TextView).apply {
                isSelected = index == selected
                setTextColor(if (isSelected) onAccent else ink)
                background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 44)),
                    if (isSelected) pill(accent) else null, pill(-1))
            }
        }
        repaint?.invoke()
    }
}
