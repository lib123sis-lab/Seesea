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

    /**
     * D-04：空格键上一根手指同时承担「长按弹键盘切换面板」和「横向滑动移光标」。
     * 空格分支要求和空白区一样**横向必须占优**：否则手指略向下/向上的抖动在 10dp 处就被
     * 当成光标拖拽并 [android.view.ViewGroup.requestDisallowInterceptTouchEvent]，长按永远等不到
     * 超时，面板打不开。反过来说横向占优时这里才拦截，方向不占优就把事件留给空格键自己处理。
     */
    fun intercept(space: Boolean, dx: Float, dy: Float, spaceSlop: Float, blankSlop: Float): Boolean =
        if (space) abs(dx) >= spaceSlop && abs(dx) > abs(dy)
        else abs(dx) > blankSlop && abs(dx) > abs(dy)

    fun route(nativeComposition: Boolean, current: Boolean): Route = when {
        !current -> Route.DROP
        nativeComposition -> Route.ENGINE
        else -> Route.HOST
    }
}
