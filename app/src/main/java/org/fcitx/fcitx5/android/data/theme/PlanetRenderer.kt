// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.*
import kotlin.math.*

/** Allocated only for an active solar-system scene. Coordinates are local to the deck. */
internal class PlanetRenderer(body: String, private val orbit: CelestialOrbit) {
    private val track = OrbitTrack(orbit)
    private val surface = if (body != "Moon" && body != "Halley") SurfaceMotion(body) else null
    private val sun = body == "Sun"
    private val moon = body == "Moon"
    private val comet = body == "Halley"
    private val centerX = when (body) {
        "Jupiter" -> .712f
        "Neptune" -> .485f
        else -> .5f
    }
    private val centerY = when (body) {
        "Earth", "Saturn" -> .51f
        "Pluto" -> .49f
        "Sun" -> .501f
        else -> .5f
    }
    private val relight = !sun && body != "Jupiter" && body != "Saturn"
    private val rings = body == "Saturn"
    private val crop = when (body) {
        "Earth" -> .338f
        "Sun" -> .408f
        "Mercury" -> .454f
        "Venus" -> .275f
        "Uranus" -> .398f
        "Neptune" -> .425f
        "Pluto" -> .424f
        "Mars" -> .496f
        "Jupiter" -> .585f
        "Saturn" -> .298f
        else -> .433f
    }
    private val space = Paint().apply {
        shader = RadialGradient(.48f, .45f, .72f, 0x39051023, 0x9a030815.toInt(), Shader.TileMode.CLAMP)
    }
    private val night = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (body == "Jupiter") Color.BLACK else 0xff090d18.toInt()
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val halo = Paint().apply {
        val color = when (body) {
            "Sun" -> 0xffffa334
            "Venus" -> 0xffffaf64
            "Uranus" -> 0xff90ecf5
            "Neptune" -> 0xff678fff
            "Pluto" -> 0xffdab59c
            "Earth" -> 0xff56bcff
            "Jupiter" -> 0xffdfbc9f
            "Mars" -> 0xfff88251
            "Saturn" -> 0xffffdb94
            else -> 0xfff2edff
        }.toInt()
        shader = RadialGradient(0f, 0f, 1.42f, intArrayOf(color, color, color and 0xffffff),
            floatArrayOf(0f, .69f, 1f), Shader.TileMode.CLAMP)
    }
    private val screen = if (rings) android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN) else null
    private val disc = Path().apply { addCircle(0f, 0f, 1f, Path.Direction.CW) }
    private val shadow = Path()

    fun draw(canvas: Canvas, photo: Bitmap, time: Double, w: Float, h: Float) {
        val size = min(w, h)
        val radius = size * (if (rings) .13f else .284f)
        ink.color = Color.WHITE
        canvas.save()
        canvas.scale(w, h)
        canvas.drawRect(0f, 0f, 1f, 1f, space)
        canvas.restore()
        if (!comet) {
            for (j in 1..68) {
                ink.alpha = 44 + j * 47 % 86
                canvas.drawCircle((j * .618034f % 1) * w, ((j * 73) % 101) / 101f * h,
                    size * (.0015f + j % 5 * .00052f), ink)
            }
        }
        val mean = orbit.mean(time)
        val u = orbit.eccentric(mean)
        if (comet) {
            val scale = maxOf(w / photo.width, h / photo.height)
            canvas.save()
            canvas.translate(w * .5f, h * .5f)
            canvas.scale(scale, scale)
            ink.alpha = 155
            canvas.drawBitmap(photo, -photo.width * .5f, -photo.height * .5f, ink)
            canvas.restore()
        }
        track.place(canvas, w, h, when {
            comet -> size * .035f
            rings -> radius * 2.58f
            else -> radius
        }, u, moon, comet)
        if (!comet) {
            canvas.scale(radius, radius)
            halo.alpha = if (sun) 108 else 65
            canvas.drawCircle(0f, 0f, 1.42f, halo)
            canvas.drawCircle(0f, 0f, .997f, night)
            if (rings) {
                canvas.rotate(orbit.tilt - 3f)
                ink.xfermode = screen
            } else canvas.clipPath(disc)
            canvas.save()
            val scale = 1f / (min(photo.width, photo.height) * crop)
            if (moon) {
                val rocking = orbit.libration(mean, u)
                canvas.translate(sin(rocking).toFloat(), 0f)
                canvas.scale(1.12f, 1.12f)
            }
            canvas.scale(scale, scale)
            ink.alpha = 243
            canvas.drawBitmap(photo, -photo.width * centerX, -photo.height * centerY, ink)
            canvas.restore()
            ink.xfermode = null
            if (rings) surface?.ringParticles(canvas, orbit.spin(time))
            canvas.clipPath(disc)
            if (moon) {
                // Synodic phase includes the equation of centre, relative to Earth.
                val phase = 2 * Math.PI * time / orbit.loopSeconds * orbit.periodDays / 29.53059 +
                    orbit.libration(mean, u) + Math.toRadians(297.85)
                drawPhase(canvas, phase)
            } else {
                surface?.draw(canvas, orbit.spin(time), if (rings) 3f else orbit.tilt)
                if (relight) {
                    canvas.save()
                    canvas.rotate(Math.toDegrees(atan2(orbit.y(u), orbit.x(u))).toFloat())
                    drawShadow(canvas, orbit.observerDepth(u).toFloat(), 0x65061126)
                    canvas.restore()
                }
            }
        }
    }

    private fun drawPhase(canvas: Canvas, phase: Double) {
        if (sin(phase) > 0) canvas.scale(-1f, 1f)
        drawShadow(canvas, cos(phase).toFloat(), 0xb0061126.toInt())
    }

    private fun drawShadow(canvas: Canvas, width: Float, shade: Int) {
        shadow.rewind()
        shadow.arcTo(-1f, -1f, 1f, 1f, -90f, 180f, true)
        val extent = kotlin.math.abs(width)
        shadow.arcTo(-extent, -1f, extent, 1f, 90f, if (width > 0) 180f else -180f, false)
        shadow.close()
        ink.color = shade
        canvas.drawPath(shadow, ink)
    }
}
