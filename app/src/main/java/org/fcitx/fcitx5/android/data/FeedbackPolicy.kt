/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import org.fcitx.fcitx5.android.data.InputFeedbacks.InputFeedbackMode

/**
 * 「跟随系统」的判定只在这里做一次。
 *
 * 音效与触感原来各写一段 `when`，两段的语义一模一样：Enabled 永远放行、Disabled 永远拦下、
 * FollowingSystem 才去看系统的 `SOUND_EFFECTS_ENABLED` / `HAPTIC_FEEDBACK_ENABLED`。
 * 抽出来是为了能单测——这是用户最容易感知错的行为（关掉系统音效后键盘还在响）。
 */
internal object FeedbackPolicy {

    fun allowed(mode: InputFeedbackMode, systemEnabled: Boolean): Boolean = when (mode) {
        InputFeedbackMode.Enabled -> true
        InputFeedbackMode.Disabled -> false
        InputFeedbackMode.FollowingSystem -> systemEnabled
    }
}
