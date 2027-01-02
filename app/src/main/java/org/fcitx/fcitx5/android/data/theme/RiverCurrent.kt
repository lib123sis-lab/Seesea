// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*
import kotlin.math.*

/** Advection of the photographed surface, in the same coordinates as the shore mask. */
internal class RiverCurrent(
    scene: String, private val water: Path, width: Float, height: Float
) {
    private val period = 2.1
    private val cols = 48
    private val rows = 72
    private val tidalReach = scene == "Thames"
    private val stride = (cols + 1) * 2
    private val base = FloatArray(stride * (rows + 1))
    private val velocity = FloatArray(base.size)
    private val first = FloatArray(base.size)
    private val second = FloatArray(base.size)
    private val third = FloatArray(base.size)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val start = IntArray(rows + 1) { cols + 1 }
    private val end = IntArray(rows + 1) { -1 }

    init {
        val wet = Region().apply { setPath(water, Region(0, 0, width.toInt(), height.toInt())) }
        val horizon = 550f
        for (r in 0..rows) {
            val y = r * height / rows
            val depth = ((y - horizon) / (height - horizon)).coerceIn(0f, 1f)
            for (c in 0..cols) {
                val x = c * width / cols
                val j = r * stride + 2 * c
                base[j] = x
                base[j+1] = y
                if (r == 0 || r == rows || c == 0 || c == cols || !wet.contains(x.toInt(), y.toInt())) continue
                start[r] = min(start[r], c)
                end[r] = c
                // Banks retard the current. Test upstream and downstream only at setup.
                val reach = 20
                var clearance = 0
                for (step in 1..4) {
                    val dx = reach * step / 4
                    val dy = dx / 2
                    val ix = x.toInt()
                    val iy = y.toInt()
                    if (!wet.contains(ix - dx, iy) || !wet.contains(ix + dx, iy) ||
                        !wet.contains(ix, iy - dy) || !wet.contains(ix, iy + dy)) break
                    clearance++
                }
                val speed = (.27f + .73f * depth) * (.14f + .215f * clearance) *
                    (1f + .13f * sin(x * .039f + y * .058f))
                velocity[j] = speed * (if (tidalReach) -29f else 26f)
                velocity[j+1] = speed * 4f
            }
        }
        base.copyInto(first)
        base.copyInto(second)
        base.copyInto(third)
    }

    // Two independent wave trains disturb the reflections across the current.
    // Precompute the columns; only wet rows need trigonometry when time advances.
    private val cosA = FloatArray(cols + 1) { cos(it * .63f) }
    private val sinA = FloatArray(cols + 1) { sin(it * .63f) }
    private val cosB = FloatArray(cols + 1) { cos(it * 1.46f) }
    private val sinB = FloatArray(cols + 1) { sin(it * 1.46f) }
    private var meshTime = Double.NaN
    private var middleAlpha = 0
    private var topAlpha = 0

    private fun prepare(time: Double) {
        // Three equally spaced Hann windows. Their weights sum to 1 and their
        // squares sum to 1/2: crossfading should not pulse the whole river's contrast.
        // Integrate current before sampling the mesh. Reversing displacement
        // directly would make reflections jump and flatten at slack water.
        val clock = if (tidalReach) WaterClock.transport(time) else time
        val phase = WaterClock.phase(clock, period)
        val travel = phase.toFloat() - .5f
        val next = travel + 1f / 3f
        val last = travel + 2f / 3f
        val bottomWeight = (1.0 - cos(2 * PI * phase)) / 3.0
        val topWeight = (1.0 - cos(2 * PI * (phase + 2.0 / 3))) / 3.0
        // Source-over attenuates the middle pass once more when the top is drawn.
        middleAlpha = (255 * (1.0 - bottomWeight / (1.0 - topWeight))).roundToInt()
        topAlpha = (255 * topWeight).roundToInt()
        val angle = time * (if (tidalReach) 2.65 else 3.2)
        for (row in 1 until rows) {
            if (end[row] < 0) continue
            val a = (angle - row * 1.32).toFloat()
            val b = (angle * 1.47 + row * .83).toFloat()
            val sa = sin(a)
            val ca = cos(a)
            val sb = sin(b)
            val cb = cos(b)
            for (column in start[row]..end[row]) {
                val j = row * stride + column * 2
                val u = sa * cosA[column] + ca * sinA[column]
                val v = sb * cosB[column] - cb * sinB[column]
                val dx = velocity[j] * (.064f * u + .029f * v)
                val dy = velocity[j+1] * (.12f * v - .08f * u)
                first[j] = base[j] + velocity[j] * travel + dx
                second[j] = base[j] + velocity[j] * next + dx
                first[j+1] = base[j+1] + velocity[j+1] * travel + dy
                second[j+1] = base[j+1] + velocity[j+1] * next + dy
                third[j] = base[j] + velocity[j] * last + dx
                third[j+1] = base[j+1] + velocity[j+1] * last + dy
            }
        }
        meshTime = time
    }

    fun draw(canvas: Canvas, image: Bitmap, time: Double) {
        if (time != meshTime) prepare(time)
        val save = canvas.save()
        canvas.clipPath(water)
        if (middleAlpha < 255) {
            paint.alpha = 255
            canvas.drawBitmapMesh(image, cols, rows, first, 0, null, 0, paint)
        }
        paint.alpha = middleAlpha
        canvas.drawBitmapMesh(image, cols, rows, second, 0, null, 0, paint)
        if (topAlpha > 0) {
            paint.alpha = topAlpha
            canvas.drawBitmapMesh(image, cols, rows, third, 0, null, 0, paint)
        }
        canvas.restoreToCount(save)
    }
}
