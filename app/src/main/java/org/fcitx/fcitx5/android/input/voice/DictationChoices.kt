// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.SpannableString
import android.text.Spanned
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.input.translation.DictationContext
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
    private val thirdTitle get() = rows.getChildAt(4) as TextView
    private val thirdBody get() = rows.getChildAt(5) as TextView

    fun dismiss() {
        // A queued accessibility click may arrive even after removal from the hierarchy.
        selectedOnce = true
        retry = null
        paintAgain = null
    }

    fun pending() {
        if (selectedOnce) return
        if (bar.childCount == 2) addOption(2, "")
        failed = false
        thirdTitle.setText(labels[2])
        thirdTitle.setOnClickListener(null)
        thirdTitle.isClickable = false
        thirdButton.setText(labels[2])
        thirdButton.contentDescription = null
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
        val warning = thirdButton.contentDescription
        if (warning != null && !failed) thirdButton.append(" ⚠")
        thirdButton.isEnabled = true
        thirdBody.announceForAccessibility(if (warning == null) thirdBody.text else "$warning\n$value")
        paintAgain?.invoke()
    }

    fun review(original: String, value: String, previous: Boolean, allowRetry: Boolean) {
        val message = when {
            previous -> R.string.voice_roundtrip_previous
            DictationContext.extraText(original, value) -> R.string.voice_roundtrip_extra
            DictationContext.addedEnglish(original, value) -> R.string.voice_roundtrip_english
            DictationIntent.recipientChanged(original, value) -> R.string.voice_roundtrip_recipient
            DictationContext.amountsChanged(original, value) -> R.string.voice_roundtrip_numbers
            else -> R.string.voice_roundtrip_check
        }
        flagMeaningChange(message, allowRetry)
    }

    /** Keep one-tap selection in the usual place. A separate, underlined retry
     * in the heading can request a different prompt without committing a word. */
    fun flagMeaningChange(message: Int = R.string.voice_roundtrip_check, allowRetry: Boolean = true) {
        if (selectedOnce || bar.childCount != 3) return
        val warning = context.getString(message)
        thirdButton.contentDescription = warning
        thirdTitle.text = warning
        if (allowRetry && retry != null) {
            val action = context.getString(R.string.voice_roundtrip_retry)
            thirdTitle.text = SpannableString("$warning    $action").apply {
                setSpan(UnderlineSpan(), length - action.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            thirdTitle.setOnClickListener {
                if (!selectedOnce && thirdButton.isEnabled && !failed) {
                    InputFeedbacks.hapticFeedback(it)
                    retry?.invoke()
                }
            }
        }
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
                if (!selectedOnce && it.isEnabled) {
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
