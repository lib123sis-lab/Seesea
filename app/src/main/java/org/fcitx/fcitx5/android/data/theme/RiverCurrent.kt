// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*
import kotlin.math.*

/** Advection of the photographed surface, in the same coordinates as the shore mask. */
internal class RiverCurrent(
    scene: String, private val water: Path, width: Float, height: Float
) {
    private val gorge = scene == "Hutiaoxia"
    private val tide = scene == "Qiantang"
    private val tidalReach = scene == "Thames"
    private val river = scene == "Seine" || tidalReach
    private val period = when {
        gorge -> 1.35
        tide -> 1.8
        river -> 2.1
        else -> 3.6
    }
    private val cols = if (gorge) 90 else 48
    private val rows = if (gorge) 90 else if (river) 72 else 48
    private val stride = (cols + 1) * 2
    private val base = FloatArray(stride * (rows + 1))
    private val velocity = FloatArray(base.size)
    private val first = FloatArray(base.size)
    private val second = FloatArray(base.size)
    private val third = FloatArray(base.size)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val start = IntArray(rows + 1) { cols + 1 }
    private val end = IntArray(rows + 1) { -1 }
    // The distant gorge has very little texture after downsampling. Use two
    // scales of broken whitewater, travelling with the channel, never across the road.
    private val rapids = if (gorge) GorgeRapids() else null
    private val breaker = if (tide) RiverBreaker(floatArrayOf(0f,702f, 180f,636f, 368f,576f,
        514f,512f, 608f,454f, 654f,404f, 582f,322f, 694f,283f, 960f,259f), 1f, 310) else null

    init {
        val wet = Region().apply { setPath(water, Region(0, 0, width.toInt(), height.toInt())) }
        val horizon = when {
            tide -> 185f
            gorge -> 557f
            river -> 550f
            else -> 380f
        }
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
                val reach = if (gorge) 6 else 20
                var clearance = 0
                for (step in 1..4) {
                    val dx = reach * step / 4
                    val dy = if (gorge) dx else dx / 2
                    val ix = x.toInt()
                    val iy = y.toInt()
                    if (!wet.contains(ix - dx, iy) || !wet.contains(ix + dx, iy) ||
                        !wet.contains(ix, iy - dy) || !wet.contains(ix, iy + dy)) break
                    clearance++
                }
                val speed = (.27f + .73f * depth) * (.14f + .215f * clearance) *
                    (1f + .13f * sin(x * .039f + y * .058f))
                val turn = ((x - 370f) / 290f).coerceIn(0f, 1f)
                velocity[j] = speed * when (scene) {
                    "Qiantang" -> 18f + 17f * turn
                    "Hutiaoxia" -> 15f
                    "Thames" -> -29f
                    "Seine" -> 26f
                    else -> 18f
                }
                velocity[j+1] = speed * when {
                    tide -> 20f - 14f * turn
                    gorge -> 9f
                    river -> 4f
                    else -> 6f
                }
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
        val angle = time * (if (gorge) 4.1 else if (tide) 2.4 else if (tidalReach) 2.65 else if (river) 3.2 else 1.35)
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
        breaker?.draw(canvas, time)
        rapids?.draw(canvas, time)
        canvas.restoreToCount(save)
    }
}

private class GorgeRapids {
    private val random = kotlin.random.Random(476)
    private fun texture(size: Int, opacity: Int): Paint {
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size) {
            val foam = random.nextFloat()
            if (foam > .55f) Color.argb(((foam - .55f) * 2 * opacity).toInt(), 255, 255, 251)
            else Color.argb(((.55f - foam) * opacity).toInt(), 129, 115, 94)
        }
        tile.setPixels(pixels, 0, size, 0, 0, size, size)
        return Paint(Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    private val eddies = texture(64, 112)
    private val foam = texture(128, 127)

    fun draw(canvas: Canvas, time: Double) {
        canvas.translate(980f, 563f)
        canvas.rotate(28f)
        fun layer(paint: Paint, size: Int, speed: Double, length: Float, breadth: Float) {
            val save = canvas.save()
            canvas.scale(length, breadth)
            canvas.translate((time * speed / length % size).toFloat(), 0f)
            canvas.drawRect(-size - 32f, -48f, 256f, 48f, paint)
            canvas.restoreToCount(save)
        }
        layer(eddies, 64, 14.0, 8f, 5f)
        layer(foam, 128, 21.0, 4f, 2.2f)
    }
}
