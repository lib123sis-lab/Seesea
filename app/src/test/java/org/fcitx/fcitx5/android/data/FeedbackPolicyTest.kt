/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import org.fcitx.fcitx5.android.data.InputFeedbacks.InputFeedbackMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 钉住「跟随系统」的三态语义：Enabled 不看系统、Disabled 不看系统、只有 FollowingSystem 才读系统开关。
 *
 * 这条链路出过两次真事：系统音效关着键盘还在响（`systemSoundEffects` 没刷新）、
 * 以及开关改了要等键盘重新弹出（`syncSystemPrefs()` 只在 `onWindowShown` 调）。
 */
class FeedbackPolicyTest {

    @Test
    fun enabledIgnoresTheSystemSwitch() {
        assertTrue(FeedbackPolicy.allowed(InputFeedbackMode.Enabled, systemEnabled = true))
        assertTrue(FeedbackPolicy.allowed(InputFeedbackMode.Enabled, systemEnabled = false))
    }

    @Test
    fun disabledIgnoresTheSystemSwitch() {
        assertFalse(FeedbackPolicy.allowed(InputFeedbackMode.Disabled, systemEnabled = true))
        assertFalse(FeedbackPolicy.allowed(InputFeedbackMode.Disabled, systemEnabled = false))
    }

    @Test
    fun followingSystemTracksTheSwitch() {
        assertTrue(FeedbackPolicy.allowed(InputFeedbackMode.FollowingSystem, systemEnabled = true))
        assertFalse(FeedbackPolicy.allowed(InputFeedbackMode.FollowingSystem, systemEnabled = false))
    }
}
