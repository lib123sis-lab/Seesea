// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.*

/** A single affine projection for the path, focus, moving object and antisolar tail. */
internal class OrbitTrack(private val orbit: CelestialOrbit) {
    private val path = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private var width = 0f
    private var height = 0f
    private var inset = 0f
    private var scale = 0f
    private var fx = 0f
    private var fy = 0f

    private fun resize(w: Float, h: Float, r: Float) {
        if (w == width && h == height && r == inset) return
        width = w
        height = h
        inset = r
        val cx = (orbit.x(0.0) + orbit.x(PI)) / 2
        val cy = (orbit.y(0.0) + orbit.y(PI)) / 2
        val rx = hypot(orbit.x(0.0) - cx, orbit.x(PI / 2) - cx)
        val ry = hypot(orbit.y(0.0) - cy, orbit.y(PI / 2) - cy)
        scale = min((w * .46 - r) / rx, (h * .46 - r) / ry).toFloat()
        fx = w / 2 - (cx * scale).toFloat()
        fy = h / 2 - (cy * scale).toFloat()
        path.rewind()
        for (j in 0..192) {
            val u = CelestialOrbit.TAU * j / 192
            val x = fx + (orbit.x(u) * scale).toFloat()
            val y = fy + (orbit.y(u) * scale).toFloat()
            if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    fun place(c: Canvas, w: Float, h: Float, radius: Float, u: Double, moon: Boolean, comet: Boolean) {
        val size = min(w, h)
        resize(w, h, radius)
        line.color = 0x55dce9ff
        line.strokeWidth = max(1f, size * .0016f)
        c.drawPath(path, line)
        light.color = if (orbit.e == 0.0) 0xffe6dcff.toInt() else if (moon) 0xff95cfff.toInt() else 0xffffe4ad.toInt()
        for (j in 4 downTo 1) {
            light.alpha = if (j == 1) 222 else 52 / j
            c.drawCircle(fx, fy, j * size * (if (moon) .033f else .012f), light)
        }
        val dx = (orbit.x(u) * scale).toFloat()
        val dy = (orbit.y(u) * scale).toFloat()
        if (comet) {
            // Equal-time history along the orbit, visually distinct from the antisolar ion tail.
            val mean = u - orbit.e * sin(u)
            light.color = 0xffbdeaff.toInt()
            for (j in 28 downTo 1) {
                val previous = orbit.eccentric(mean - j * .0025)
                light.alpha = (29 - j) * 4
                c.drawCircle(fx + (scale * orbit.x(previous)).toFloat(),
                    fy + (scale * orbit.y(previous)).toFloat(), size * .008f, light)
            }
        }
        c.translate(fx + dx, fy + dy)
        if (comet) {
            // Solar irradiance falls as r^-2. The ion tail points away from the Sun.
            val relative = (1 - orbit.e) / (1 - orbit.e * cos(u))
            val length = (size * .36 * relative * relative).toFloat()
            for (j in 1..26) {
                val f = j / 26f
                light.alpha = (135 * relative * relative * (1 - f)).toInt()
                c.drawCircle(dx / scale * length * f / (1 - orbit.e).toFloat(),
                    dy / scale * length * f / (1 - orbit.e).toFloat(), size * (.008f + f * .009f), light)
            }
            for (j in 3 downTo 1) {
                light.alpha = 22 * (4 - j)
                c.drawCircle(0f, 0f, size * j * .015f, light)
            }
            light.alpha = 240
            c.drawCircle(0f, 0f, size * .012f, light)
        }
    }
}

/** Tracers on the visible hemisphere; the archive photograph never supplies a fictitious far side. */
internal class SurfaceMotion(body: String) {
    private val bands = AtmosphericBands.forBody(body)
    private val glint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curve = Path()

    // Project Cassini's ring plane. The near arc crosses the planet, the far arc is occulted.
    private val radiiKm = doubleArrayOf(96000.0, 112000.0, 125000.0, 134000.0)
    private val speeds = DoubleArray(radiiKm.size) {
        sqrt(37931206.0 / radiiKm[it].pow(3)) * .44401 * 86400 / CelestialOrbit.TAU
    }

    fun ringParticles(c: Canvas, spin: Double) {
        glint.style = Paint.Style.FILL
        glint.color = 0xa5fff4d7.toInt()
        c.save()
        c.rotate(3f)
        for (j in radiiKm.indices) {
            val r = radiiKm[j] * 2.52 / 136770
            for (m in 0..2) {
                val theta = spin * speeds[j] + j * 1.25 + m * CelestialOrbit.TAU / 3
                val x = r * cos(theta)
                val y = -.48 * r * sin(theta)
                if (y < 0 && x * x + y * y < 1) continue
                c.drawCircle(x.toFloat(), y.toFloat(), .024f, glint)
            }
        }
        c.restore()
    }

    fun draw(c: Canvas, angle: Double, tilt: Float) {
        c.save()
        c.rotate(tilt)
        glint.color = 0xffffefd2.toInt()
        glint.strokeWidth = .009f
        for (j in bands.indices) {
            val band = bands[j]
            val y = band.y
            val radius = band.radius
            val phase = angle * band.rate + j * 2.4
            for (k in 0..2) {
                val t = phase + k * CelestialOrbit.TAU / 3
                if (cos(t) <= 0) continue
                glint.alpha = (cos(t) * 137).roundToInt()
                glint.style = Paint.Style.STROKE
                curve.rewind()
                for (n in 0..10) {
                    val q = t - .025 * n
                    if (cos(q) <= 0) break
                    val x = (sin(q) * radius).toFloat()
                    if (n == 0) curve.moveTo(x, y.toFloat()) else curve.lineTo(x, y.toFloat())
                }
                c.drawPath(curve, glint)
                glint.style = Paint.Style.FILL
                c.drawCircle((sin(t) * radius).toFloat(), y.toFloat(), .017f, glint)
            }
        }
        c.restore()
    }
}
