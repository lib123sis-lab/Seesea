// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import kotlin.math.*

/** Frozen osculating ellipses, not wall-clock ephemerides. Units and sources in docs/celestial-motion.md. */
internal class CelestialOrbit(
    val e: Double, inclination: Double, node: Double, perihelion: Double,
    val periodDays: Double, val spinDays: Double, val tilt: Float, private val initial: Double
) {
    companion object {
        const val TAU = 2 * PI
        // e, inclination, ascending node, longitude of periapsis, orbit, signed spin,
        // projected axial inclination (retrograde sign already in spin), starting mean anomaly.
        private val orbits = mapOf(
            // Galactic plane, local circular approximation, no heliocentric ellipse.
            "Sun" to CelestialOrbit(0.0, 0.0, 0.0, 0.0, 230e6 * 365.25, 25.0, 7.25f, 40.0),
            "Mercury" to CelestialOrbit(.20563593, 7.005, 48.331, 77.458, 87.969, 58.6462, .034f, 174.793),
            "Venus" to CelestialOrbit(.00677672, 3.395, 76.68, 131.602, 224.701, -243.018, -2.64f, 50.377),
            "Earth" to CelestialOrbit(.01671123, 0.0, 0.0, 102.938, 365.256, .99726968, 23.44f, -2.473),
            "Mars" to CelestialOrbit(.09339410, 1.850, 49.56, -23.944, 686.98, 1.02595676, 25.19f, 19.39),
            "Jupiter" to CelestialOrbit(.04838624, 1.304, 100.474, 14.728, 4332.59, .41354, 3.13f, 19.668),
            "Saturn" to CelestialOrbit(.05386179, 2.486, 113.662, 92.599, 10759.22, .44401, 26.73f, -42.645),
            "Uranus" to CelestialOrbit(.04725744, .773, 74.017, 170.954, 30688.5, -.71833, -82.23f, 142.284),
            "Neptune" to CelestialOrbit(.00859048, 1.77, 131.784, 44.965, 60182.0, .67125, 28.32f, -100.085),
            "Pluto" to CelestialOrbit(.2488273, 17.14, 110.304, 224.069, 90560.0, -6.3872, -57.47f, 14.86),
            // Average geocentric lunar orbit, node and apsis at J2000.
            "Moon" to CelestialOrbit(.0549, 5.145, 125.045, 83.353, 27.32166, 27.32166, 1.54f, 134.96),
            // JPL SBDB 1P, epoch JD 2439875.5. Start shortly before perihelion.
            "Halley" to CelestialOrbit(.967935996, 162.19053, 59.09895, 171.34038, 27728.046, 0.0, 0f, -12.0)
        )
        operator fun get(body: String) = orbits[body]
    }

    private val n = Math.toRadians(node)
    private val w = Math.toRadians(perihelion - node)
    private val i = Math.toRadians(inclination)
    private val minor = sqrt(1 - e * e)
    private val xx = cos(n) * cos(w) - sin(n) * sin(w) * cos(i)
    private val xy = -cos(n) * sin(w) - sin(n) * cos(w) * cos(i)
    private val yx = sin(n) * cos(w) + cos(n) * sin(w) * cos(i)
    private val yy = -sin(n) * sin(w) + cos(n) * cos(w) * cos(i)
    // View 30 degrees above the reference plane. Convert north to screen-up.
    fun x(anomaly: Double) = xx * (cos(anomaly) - e) + xy * minor * sin(anomaly)
    fun y(anomaly: Double): Double {
        val a = cos(anomaly) - e
        val b = minor * sin(anomaly)
        return -.5 * (yx * a + yy * b) - sqrt(.75) * sin(i) * (sin(w) * a + cos(w) * b)
    }

    /** Observer depth in the same orthogonal basis as x and y, normalized by radius. */
    fun observerDepth(anomaly: Double): Double {
        val a = cos(anomaly) - e
        val b = minor * sin(anomaly)
        val z = .5 * sin(i) * (sin(w) * a + cos(w) * b) - sqrt(.75) * (yx * a + yy * b)
        return (z / (1 - e * cos(anomaly))).coerceIn(-1.0, 1.0)
    }

    fun eccentric(mean: Double): Double {
        val m = Math.IEEEremainder(mean, TAU)
        var u = if (e < .8) m else if (m < 0) -PI else PI
        repeat(16) {
            val d = (u - e * sin(u) - m) / (1 - e * cos(u))
            u -= d
            if (abs(d) < 1e-12) return u
        }
        return u
    }

    // Log-compress periods between themes. Time within each revolution is linear.
    val loopSeconds = 38.0 + 10.0 * ln(periodDays / 27.32166)
    fun mean(seconds: Double) = Math.toRadians(initial) + TAU * seconds / loopSeconds
    fun spin(seconds: Double): Double {
        if (spinDays == 0.0) return 0.0
        // A separate close-up clock avoids aliasing thousands of turns into one revolution.
        val days = min(periodDays / loopSeconds, abs(spinDays) / 16.0) * seconds
        return TAU * days / spinDays
    }
    fun libration(mean: Double, u: Double) =
        Math.IEEEremainder(atan2(minor * sin(u), cos(u) - e) - mean, TAU)
}
