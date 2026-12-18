// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.*

/** Alt-azimuth tracking without a field derotator. Each pass straddles upper transit. */
internal class SiderealField private constructor(declination: Double, private val crab: Boolean) {
    private val dec = Math.toRadians(declination)
    // Two virtual observatories, chosen to keep each pass well above the horizon.
    private val latitude = Math.toRadians(if (declination < -26) -54.0 else 42.0)
    private val meridian = if (latitude < dec) PI else 0.0
    private val halfArc = atan(tan(Math.toRadians(9.0)) * abs(tan(latitude) * cos(dec) - sin(dec)))
    private val span = 2 * halfArc / RATE
    private val overlap = span * .14

    fun angle(hour: Double) = Math.IEEEremainder(
        atan2(sin(hour), tan(latitude) * cos(dec) - sin(dec) * cos(hour)) - meridian, 2 * PI
    )

    fun draw(canvas: Canvas, photo: Bitmap, ink: Paint, seconds: Double, w: Float, h: Float) {
        val phase = (seconds + span / 2) % (span - overlap)
        val a = (phase / overlap).coerceAtMost(1.0)
        val mix = a * a * (3 - 2 * a)
        if (phase < overlap) exposure(canvas, photo, ink, phase + span - overlap, w, h, 221)
        exposure(canvas, photo, ink, phase, w, h, (221 * mix).roundToInt())
    }

    private fun exposure(c: Canvas, image: Bitmap, ink: Paint, phase: Double, w: Float, h: Float, alpha: Int) {
        val roll = angle(phase * RATE - halfArc)
        // Constant cover at both extrema keeps the edges offscreen without zoom pumping.
        val margin = abs(sin(angle(halfArc))).toFloat()
        val scale = max((w + h * margin) / image.width, (h + w * margin) / image.height)
        c.save()
        c.translate(w / 2, h / 2)
        c.rotate(Math.toDegrees(roll).toFloat())
        c.scale(scale, scale)
        ink.alpha = alpha
        c.drawBitmap(image, -image.width * .5f, -image.height * .5f, ink)
        if (crab) CrabFilaments.draw(c, image.width, phase, ink, alpha)
        c.restore()
    }

    companion object {
        // One simulated minute per second. Apparent sky rotation is sidereal, not solar.
        private const val RATE = 2 * PI * 60 / 86164.0905
        private val declinations = mapOf(
            "Aries" to 25.24, "Taurus" to 22.01, "Gemini" to 20.91,
            "Cancer" to 7.04, "Leo" to 12.99, "Virgo" to -11.62,
            "Libra" to -16.69, "Scorpius" to -37.10, "Sagittarius" to -24.38,
            "Capricornus" to -19.84, "Aquarius" to -20.84, "Pisces" to 15.78
        )
        operator fun get(body: String) = declinations[body]?.let { SiderealField(it, body == "Taurus") }
    }
}
