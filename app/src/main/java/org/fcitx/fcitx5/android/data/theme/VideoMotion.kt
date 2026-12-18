// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import kotlin.math.abs

/** Compare tiny luminance grids. Resist abrupt global translation without following a pan. */
internal class VideoMotion {
    private val previous = IntArray(W * H)
    private var ready = false
    var x = 0f
        private set
    var y = 0f
        private set
    var luminance = 128f
        private set

    fun sample(pixels: IntArray) {
        var sum = 0
        for (i in pixels.indices) {
            val color = pixels[i]
            pixels[i] = (((color shr 16) and 255) + 2 * ((color shr 8) and 255) + (color and 255)) / 4
            sum += pixels[i]
        }
        luminance += .2f * (sum.toFloat() / pixels.size - luminance)
        if (ready) {
            fun cost(dx: Int, dy: Int): Int {
                var error = 0
                for (row in 2 until H - 2 step 2) {
                    for (col in 2 until W - 2 step 2) {
                        val i = row * W + col
                        error += abs(previous[i] - pixels[i + dx + W * dy])
                    }
                }
                return error
            }
            val base = cost(0, 0)
            var best = base
            var u = 0
            var v = 0
            if (base > 650) for (dy in -2..2) for (dx in -2..2) {
                val next = cost(dx, dy) + (abs(dx) + abs(dy)) * 80
                if (next < best) { best = next; u = dx; v = dy }
            }
            x *= .52f
            y *= .52f
            if (best < base * .53f && best < 4500) {
                x = (x - u * .55f / W).coerceIn(-.024f, .024f)
                y = (y - v * .55f / H).coerceIn(-.024f, .024f)
            }
        }
        pixels.copyInto(previous)
        ready = true
    }

    companion object {
        const val W = 48
        const val H = 32
    }
}
