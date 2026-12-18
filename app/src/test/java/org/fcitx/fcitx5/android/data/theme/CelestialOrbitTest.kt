// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class CelestialOrbitTest {
    @Test fun keplerResidualAndClosedProjection() {
        for (body in "Earth Moon Sun Mercury Venus Mars Jupiter Saturn Uranus Neptune Pluto Halley".split(" ")) {
            val orbit = requireNotNull(CelestialOrbit[body])
            for (j in -360..360) {
                val mean = Math.toRadians(j.toDouble())
                val u = orbit.eccentric(mean)
                val radius = 1 - orbit.e * cos(u)
                assertEquals(body, 1.0, (hypot(orbit.x(u), orbit.y(u)) / radius).pow(2) +
                    orbit.observerDepth(u).pow(2), 1e-10)
                assertEquals(body, Math.IEEEremainder(mean, 2 * PI), u - orbit.e * sin(u), 1e-10)
            }
            val a = orbit.eccentric(orbit.mean(0.0))
            val b = orbit.eccentric(orbit.mean(orbit.loopSeconds))
            assertEquals(orbit.x(a), orbit.x(b), 1e-10)
            assertEquals(orbit.y(a), orbit.y(b), 1e-10)
        }
    }

    @Test fun retrogradeResonanceAndLibration() {
        for (name in listOf("Venus", "Uranus", "Pluto")) assertTrue(CelestialOrbit[name]!!.spin(1.0) < 0)
        val mercury = CelestialOrbit["Mercury"]!!
        assertEquals(3 * PI, mercury.spin(mercury.loopSeconds), .001)
        val moon = CelestialOrbit["Moon"]!!
        assertEquals(2 * PI, moon.spin(moon.loopSeconds), 1e-8)
        assertTrue(moon.libration(PI / 2, moon.eccentric(PI / 2)) in 0.10..0.12)
        fun area(body: String): Double {
            val o = CelestialOrbit[body]!!
            return o.x(0.0) * o.y(.01) - o.y(0.0) * o.x(.01)
        }
        assertTrue(area("Halley") * area("Earth") < 0)
    }
}
