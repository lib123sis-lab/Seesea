// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

/** Only a visible character with every motion gate open may schedule another gesture. */
object MascotMotionPolicy {
    internal fun blend(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    internal fun fitTop(requested: Float, inset: Int, available: Float, height: Float): Float =
        requested.coerceIn(inset.toFloat(), inset + (available - height).coerceAtLeast(0f))

    fun canAnimate(
        visible: Boolean,
        selectedTheme: Int,
        enabled: Boolean,
        appAnimationsEnabled: Boolean,
        powerSave: Boolean,
        systemAnimationsEnabled: Boolean,
        sessionAllowed: Boolean
    ) = visible && selectedTheme in 0..2 && enabled && appAnimationsEnabled &&
        !powerSave && systemAnimationsEnabled && sessionAllowed
}
