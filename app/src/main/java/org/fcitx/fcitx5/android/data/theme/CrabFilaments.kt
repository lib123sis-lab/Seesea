// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.sin

/** Sampled Hubble displacements in the central 1080px square. See docs/celestial-motion.md. */
internal object CrabFilaments {
    private val tracks = intArrayOf(
        691,265,695,257, 839,543,847,543, 396,853,392,861, 781,489,788,488,
        933,650,943,652, 484,291,483,284, 131,665,120,668, 872,480,881,478,
        878,339,887,333, 215,721,207,725, 502,880,501,889, 521,786,521,792,
        348,576,344,575, 762,598,768,599, 598,796,600,803, 267,434,260,431,
        505,154,504,144, 439,352,437,346, 785,731,792,736, 649,715,652,719,
        691,191,695,182, 298,752,292,757, 936,425,947,422, 846,614,855,615
    )

    fun draw(canvas: Canvas, width: Int, seconds: Double, paint: Paint, alpha: Int) {
        val scale = width / 1080f
        for (j in tracks.indices step 4) {
            // Stagger the 25-year tracks. Fade each endpoint before restarting.
            val t = ((seconds / 5 + j * .09549) % 1).toFloat()
            val x = tracks[j] + (tracks[j+2] - tracks[j]) * t
            val y = tracks[j+1] + (tracks[j+3] - tracks[j+1]) * t
            paint.alpha = (alpha * .65 * sin(PI * t)).toInt()
            canvas.drawCircle((x - 540) * scale, (y - 540) * scale, 2.4f * scale, paint)
        }
        paint.alpha = alpha
    }
}
