// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.abs

internal object CursorDragPolicy {
    const val SPACE_SWIPE_THRESHOLD_DP = 10f
    const val VOICE_SWIPE_DP = 24f

    const val VOICE_HOLD_MS = 120L

    // Applied during MOVE and on UP, including fast flicks with no MOVE sample.
    fun voiceEligible(dx: Float, dy: Float, threshold: Float, consumed: Boolean, held: Boolean) =
        !held && !consumed && -dy >= threshold && -dy > abs(dx) * 1.25f

    enum class Route { ENGINE, HOST, DROP }

    // Only intercept predominantly horizontal drags. Upward space swipes belong to voice.
    fun intercept(space: Boolean, dx: Float, dy: Float, spaceSlop: Float, blankSlop: Float): Boolean =
        if (space) abs(dx) >= spaceSlop && abs(dx) > abs(dy)
        else abs(dx) > blankSlop && abs(dx) > abs(dy)

    fun route(nativeComposition: Boolean, current: Boolean): Route = when {
        !current -> Route.DROP
        nativeComposition -> Route.ENGINE
        else -> Route.HOST
    }
}
