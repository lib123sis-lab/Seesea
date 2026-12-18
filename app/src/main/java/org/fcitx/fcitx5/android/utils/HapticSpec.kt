// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

/** PWR-4: one table for haptic feedback so every scene uses the same intensity policy. */
object HapticSpec {

    enum class Scene(val durationMs: Long, val amplitude: Int) {
        KEY(8, 40),
        CANDIDATE(10, 55),
        COMMIT(14, 80),
        DELETE(12, 70),
        ERROR(24, 120)
    }

    data class Pattern(val durationMs: Long, val amplitude: Int)

    fun of(scene: Scene): Pattern = Pattern(scene.durationMs, scene.amplitude)

    /** Reduced-motion and low-power modes skip haptics entirely. */
    fun enabled(reducedMotion: Boolean, lowPower: Boolean, userEnabled: Boolean): Boolean =
        userEnabled && !lowPower && !reducedMotion
}