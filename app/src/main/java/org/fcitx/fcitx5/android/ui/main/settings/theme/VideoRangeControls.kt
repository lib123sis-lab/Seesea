// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.slider.RangeSlider
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.VideoSegment
import java.util.Locale

/** Segment endpoints are milliseconds in the source. Drag continuously, seek only at release. */
internal class VideoRangeControls(context: Context, private val changed: (Long, Long) -> Unit) : LinearLayout(context) {
    private val label = TextView(context).apply { textSize = 15f }
    private val slider = RangeSlider(context)
    private val frames = VideoTimeline(context)
    private var duration = 0
    private var dragging = false

    init {
        orientation = VERTICAL
        visibility = GONE
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        label.minimumHeight = (48 * resources.displayMetrics.density).toInt()
        label.gravity = Gravity.CENTER_VERTICAL
        line.addView(label, LayoutParams(0, -2, 1f))
        line.addView(TextView(context).apply {
            setText(R.string.theme_video_full)
            minimumHeight = (48 * resources.displayMetrics.density).toInt()
            gravity = Gravity.CENTER
            setOnClickListener { resetRange() }
        })
        addView(line, -1, -2)
        addView(frames, -1, (36 * resources.displayMetrics.density).toInt())
        var last = 0f
        var position = 0f
        var down = 0f
        slider.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    last = event.x
                    position = last
                    down = event.y
                    view.parent.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> {
                    val lift = (down - event.y) / resources.displayMetrics.density
                    val sensitivity = if (duration < 30000) 1f else when {
                        lift > 110 -> .02f
                        lift > 55 -> .1f
                        else -> 1f
                    }
                    position = (position + (event.x - last) * sensitivity).coerceIn(0f, view.width.toFloat())
                    last = event.x
                    event.setLocation(position, event.y)
                }
            }
            false
        }
        slider.contentDescription = context.getString(R.string.theme_video_segment)
        slider.setLabelFormatter { time(it.toLong()) }
        slider.addOnChangeListener { _, _, user ->
            updateLabel()
            if (user && !dragging) applyRange()
        }
        slider.addOnSliderTouchListener(object : RangeSlider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: RangeSlider) { dragging = true; updateLabel() }
            override fun onStopTrackingTouch(slider: RangeSlider) {
                dragging = false
                applyRange()
                updateLabel()
            }
        })
        frames.setPadding(slider.trackSidePadding, 0, slider.trackSidePadding, 0)
        addView(slider, -1, -2)
    }

    private fun time(ms: Long) = String.format(Locale.ROOT, "%02d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10)
    private fun updateLabel() {
        val v = slider.values
        if (v.size != 2) return
        val start = v.first().toLong()
        val end = v.last().toLong()
        frames.range(start.toFloat() / duration.coerceAtLeast(1), end.toFloat() / duration.coerceAtLeast(1))
        label.text = time(start) + " – " + time(end) +
            if (dragging) "\n" + context.getString(R.string.theme_video_span, time(end - start)) else ""
    }
    private fun applyRange() {
        if (duration <= 0) return
        val v = slider.values
        val range = VideoSegment(v.first().toLong(), v.last().toLong(), duration)
        changed(range.start.toLong(), if (range.end == duration) 0L else range.end.toLong())
        if (range.full) slider.values = listOf(0f, duration.toFloat())
    }

    fun resetRange() {
        if (visibility != VISIBLE || duration <= 0) return
        slider.values = listOf(0f, duration.toFloat())
        changed(0L, 0L)
    }

    fun sync(theme: Theme.Custom) {
        val bg = theme.backgroundImage
        if (bg == null || !bg.videoLoop || bg.videoDurationMs <= 0) {
            visibility = GONE
            return
        }
        frames.bind(bg.srcFilePath, bg.videoDurationMs)
        duration = bg.videoDurationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val range = VideoSegment(bg.videoStartMs, bg.videoEndMs, duration)
        slider.valueFrom = 0f
        slider.valueTo = duration.toFloat()
        slider.values = listOf(range.start.toFloat(), range.end.toFloat())
        updateLabel()
        visibility = VISIBLE
    }
}
