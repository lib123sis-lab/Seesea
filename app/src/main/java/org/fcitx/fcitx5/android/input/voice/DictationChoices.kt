// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import java.util.function.Consumer

/** A single tap selects and inserts. Neither version is committed while comparing. */
internal class DictationChoices(
    context: Context, source: String, proposal: String, private val choose: Consumer<String>
) : LinearLayout(context) {
    private fun px(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private val labels = intArrayOf(R.string.voice_choice_original, R.string.voice_choice_revision, R.string.voice_choice_roundtrip)
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val bar = LinearLayout(context).apply { setPadding(px(4), px(2), px(4), px(2)) }
    private var selectedOnce = false
    init {
        orientation = VERTICAL
        setPadding(px(12), px(4), px(12), px(6))
        addView(ScrollView(context).apply { addView(rows) }, LayoutParams(-1, 0, 1f))
        addOption(0, source)
        addOption(1, proposal)
        addView(bar, LayoutParams(-1, px(52)))
    }

    private var paintAgain: (() -> Unit)? = null

    var retry: (() -> Unit)? = null
    private var failed = false
    private val thirdButton get() = bar.getChildAt(2) as TextView
    private val thirdBody get() = rows.getChildAt(5) as TextView

    fun pending() {
        if (selectedOnce) return
        if (bar.childCount == 2) addOption(2, "")
        failed = false
        (rows.getChildAt(4) as TextView).setText(labels[2])
        thirdButton.setText(labels[2])
        thirdBody.setText(R.string.voice_roundtrip_pending)
        thirdButton.isEnabled = false
        paintAgain?.invoke()
    }

    /** An incomplete translation can be read, but never committed. */
    fun preview(prefix: String) {
        if (selectedOnce || bar.childCount != 3 || thirdButton.isEnabled) return
        thirdBody.text = prefix + "…"
    }

    fun finish(value: String?) {
        if (selectedOnce || bar.childCount != 3 || thirdButton.isEnabled) return
        // Repetition is a valid translation. Keep all three slots stable until selection.
        failed = value.isNullOrBlank()
        thirdBody.text = if (failed) context.getString(R.string.voice_roundtrip_failure) else value
        thirdButton.setText(if (failed) R.string.voice_roundtrip_retry else labels[2])
        thirdButton.isEnabled = true
        thirdBody.announceForAccessibility(thirdBody.text)
        paintAgain?.invoke()
    }

    fun flagMeaningChange() {
        (rows.getChildAt(4) as TextView).setText(R.string.voice_roundtrip_check)
    }

    private fun addOption(i: Int, body: String) {
        rows.addView(TextView(context).apply {
            setText(labels[i]); textSize = 13f
            setPadding(px(8), px(5), px(8), 0)
        })
        rows.addView(TextView(context).apply {
            text = body; textSize = 17f
            setPadding(px(8), 0, px(8), px(6))
        })
        bar.addView(TextView(context).apply {
            setText(labels[i]); textSize = 15f; gravity = Gravity.CENTER
            setOnClickListener {
                if (!selectedOnce) {
                    InputFeedbacks.hapticFeedback(it)
                    if (i == 2 && failed) {
                        retry?.invoke()
                        return@setOnClickListener
                    }
                    selectedOnce = true
                    choose.accept((rows.getChildAt(i * 2 + 1) as TextView).text.toString())
                }
            }
        }, LayoutParams(0, -1, 1f))
    }

    fun colors(ink: Int, accent: Int, onAccent: Int, surface: Int) {
        fun pill(color: Int) = GradientDrawable().apply {
            cornerRadius = px(32).toFloat()
            setColor(color)
        }
        paintAgain = { colors(ink, accent, onAccent, surface) }
        for (index in 0 until rows.childCount) (rows.getChildAt(index) as TextView).setTextColor(
            if (index % 2 == 0) ColorUtils.setAlphaComponent(ink, 202) else ink
        )
        bar.background = pill(ColorUtils.blendARGB(surface, accent, .12f))
        for (index in 0 until bar.childCount) (bar.getChildAt(index) as TextView).apply {
            setTextColor(if (index == 1) onAccent else ink)
            alpha = if (isEnabled) 1f else .6f
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 44)),
                if (index == 1) pill(accent) else null, pill(-1))
        }
    }
}
