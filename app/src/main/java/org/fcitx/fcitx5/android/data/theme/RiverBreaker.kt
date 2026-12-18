// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.*
import kotlin.random.Random

/** A fixed coastline in photo coordinates. Crests travel, run up, lose
 * momentum and drain back. Only the breaking front generates spray. */
internal class RiverBreaker(edge: FloatArray, private val scale: Float, count: Int) {
    private val front = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfffff7e4.toInt() }
    private val spray = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        color = 0xfffff9e8.toInt()
    }
    // Batch by radius and opacity so a crest never issues hundreds of canvas transforms.
    private val drops = Array(12) { FloatArray(count * 2) }
    private val used = IntArray(drops.size)
    private val path = Path()
    private val length = FloatArray(edge.size / 2).apply {
        for (i in 1..lastIndex) {
            val j = i * 2
            this[i] = this[i - 1] + hypot(edge[j] - edge[j-2], edge[j+1] - edge[j-1])
        }
    }
    private val samples = ceil(length.last() / 3f).toInt() + 1
    private val x = FloatArray(samples)
    private val y = FloatArray(samples)
    private val nx = FloatArray(samples)
    private val ny = FloatArray(samples)
    private val offset = FloatArray(samples)
    private val energy = FloatArray(samples)
    private val random = Random(817)
    private val parcels = Array(count) {
        Parcel(random.nextInt(samples), random.nextFloat(), .65f + random.nextFloat(),
            1.5f + random.nextFloat() * 5f, random.nextFloat() * 2f - 1f)
    }
    private class Parcel(val index: Int, val birth: Float, val rate: Float, val radius: Float, val drift: Float)

    init {
        var segment = 1
        for (i in x.indices) {
            val d = length.last() * i / (samples - 1)
            while (segment < length.lastIndex && length[segment] < d) segment++
            val t = (d - length[segment-1]) / (length[segment] - length[segment-1])
            val j = 2 * segment
            x[i] = edge[j-2] + t * (edge[j] - edge[j-2])
            y[i] = edge[j-1] + t * (edge[j+1] - edge[j-1])
        }
        for (i in x.indices) {
            val lo = max(0, i - 5)
            val hi = min(x.lastIndex, i + 5)
            val dx = x[hi] - x[lo]
            val dy = y[hi] - y[lo]
            val distance = hypot(dx, dy).coerceAtLeast(.01f)
            nx[i] = -dy / distance
            ny[i] = dx / distance
        }
    }

    private var preparedAt = Double.NaN

    private fun prepare(time: Double) {
        val t = time.toFloat()
        val rate = if (scale < 1f) .55f else .33f
        path.rewind()
        for (i in x.indices) {
            val phase = (t * rate + 4f - i * .004f + .066f * sin(i * .072f - t * 1.8f)) % 1f
            val run = if (phase < .34f) phase / .34f else (1f - phase) / .66f
            val power = run * run * (3f - 2f * run)
            val breakup = sin(i * .33f + t * 2.5f) + .55f * sin(i * 1.55f - t * 4.7f)
            energy[i] = power
            val distance = (power * 18f - 7f + breakup * 2.7f) * scale
            offset[i] = distance
            val px = x[i] + nx[i] * distance
            val py = y[i] + ny[i] * distance
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        for (i in x.lastIndex downTo 0) {
            val back = offset[i] - (3f + energy[i] * 8f) * scale
            path.lineTo(x[i] + nx[i] * back, y[i] + ny[i] * back)
        }
        path.close()
        used.fill(0)
        for (p in parcels) {
            val i = p.index
            val age = (p.birth + time * p.rate) % 1.0
            val force = energy[i]
            val lift = (4 * age * (1 - age)).toFloat()
            val d = offset[i] + scale * (lift * (6 + p.radius) * force - age.toFloat() * 14)
            val drift = p.drift * 14 * age.toFloat()
            val px = x[i] + nx[i] * d - ny[i] * drift
            val py = y[i] + ny[i] * d + nx[i] * drift - lift * force * p.radius
            val r = p.radius * scale * (.5f + lift)
            val opacity = (lift * (1f + 3f * force)).roundToInt()
            if (opacity == 0) continue
            val group = (opacity - 1) * 3 + (r / 3f).toInt().coerceIn(0, 2)
            val index = used[group]
            drops[group][index] = px
            drops[group][index + 1] = py
            used[group] += 2
        }
        preparedAt = time
    }

    fun draw(canvas: Canvas, time: Double) {
        if (time != preparedAt) prepare(time)
        front.alpha = 59
        canvas.drawPath(path, front)
        for (group in drops.indices) {
            if (used[group] == 0) continue
            spray.alpha = (1 + group / 3) * 27
            spray.strokeWidth = (1.7f + 2.2f * (group % 3)) * scale
            canvas.drawPoints(drops[group], 0, used[group], spray)
        }
    }
}
