// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import kotlin.math.*

internal object WaterClock {
    // M2 constituent, one hour per two seconds, zero phase at peak ebb.
    const val CYCLE = 2 * 12.4206012
    private const val OMEGA = 2 * PI / CYCLE
    // Kotlin's remainder is negative during the reverse half-cycle.
    fun phase(clock: Double, period: Double): Double {
        val thirds = clock * 3.0 / period
        return (thirds - floor(thirds)) / 3.0
    }

    fun transport(seconds: Double) = sin(seconds * OMEGA) / OMEGA
}

internal object AtmosphericBands {
    class Band(degrees: Double, wind: Double = 0.0, solar: Boolean = false) {
        val y = -sin(Math.toRadians(degrees))
        val radius = cos(Math.toRadians(degrees))
        // Eastward cloud speed relative to System III, m/s at the local parallel.
        val rate = if (solar) 1 - 11.0 / 36 * y * y
            else 1 + wind * (.41354 * 86400) / (2 * PI * 71492000 * radius)
    }

    private val rigid = Array(5) { Band(60.0 - it * 30) }
    private val solar = Array(5) { Band(60.0 - it * 30, solar = true) }
    private val jovian = arrayOf(Band(60.0), Band(30.0), Band(7.0, 100.0),
        Band(-7.0, 140.0), Band(-30.0), Band(-60.0))

    fun forBody(body: String) = when (body) {
        "Sun" -> solar
        "Jupiter" -> jovian
        else -> rigid
    }
}
