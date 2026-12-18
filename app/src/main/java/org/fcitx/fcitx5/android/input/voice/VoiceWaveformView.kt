/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.sin
import org.fcitx.fcitx5.android.design.MotionSpec

/** A travelling wave driven by microphone samples. No ticker survives a stopped recorder. */
internal class VoiceWaveformView(context: Context) : View(context) {
    private val line = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.7f * resources.displayMetrics.density
        color = Color.GRAY
    }
    private var waveColor = Color.GRAY
    var barColor: Int
        get() = waveColor
        set(value) { waveColor = value; paint.color = value; invalidate() }

    private var lastSample = 0L
    private var amplitude = 0f
    private var moving = false

    fun pushLevel(level: Float) {
        if (lastSample == 0L) moving = !MotionSpec.reduceMotion(context)
        val next = VoiceEnvelope.next(amplitude, level)
        if (lastSample != 0L && next == 0f && amplitude == 0f) return
        lastSample = SystemClock.uptimeMillis()
        amplitude = next
        invalidate()
    }

    fun clear() {
        lastSample = 0L
        amplitude = 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0 || lastSample == 0L) return
        val now = SystemClock.uptimeMillis()
        val fade = (1f - (now - lastSample) / 500f).coerceIn(0f, 1f)
        val motion = moving && amplitude > 0f && !org.fcitx.fcitx5.android.data.theme.ThemeManager.powerSaveMode
        val phase = if (motion) (now % 1800) * (2 * Math.PI / 1800) else 0.0
        val mid = height * .5f
        val crest = mid * (.08f + .83f * amplitude * fade)
        for (layer in 0..1) {
            line.rewind()
            paint.alpha = Color.alpha(barColor) * (if (layer == 0) 34 else 100) / 100
            for (i in 0..96) {
                val t = i / 96f
                val a = t * Math.PI * 6 - phase * 2 + layer * 1.8
                val wave = sin(a) * .69 + sin(a * 1.5 + phase) * .31
                val y = mid + (wave * crest * sin(t * Math.PI) * (if (layer == 0) .72 else 1.0)).toFloat()
                if (i == 0) line.moveTo(0f, y) else line.lineTo(t * width, y)
            }
            canvas.drawPath(line, paint)
        }
        if (motion && fade > 0 && isShown && windowVisibility == VISIBLE) {
            postInvalidateDelayed(org.fcitx.fcitx5.android.data.theme.ScenePower.waveformIntervalMs(context))
        }
    }
}
