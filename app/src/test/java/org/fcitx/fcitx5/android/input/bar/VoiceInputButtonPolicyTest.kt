/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.bar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「隐藏工具栏-显示语音输入按钮」: the bar navigation key doubles as the voice key whenever the
 * preference is on, so hiding the toolbar no longer removes the only voice entry.
 */
class VoiceInputButtonPolicyTest {

    @Test
    fun preferenceOnShowsVoiceInput() {
        assertTrue(VoiceInputButtonPolicy.showsVoiceInput(preferenceEnabled = true, passwordField = false))
    }

    @Test
    fun preferenceOffKeepsTheHideKeyboardKey() {
        assertFalse(VoiceInputButtonPolicy.showsVoiceInput(preferenceEnabled = false, passwordField = false))
    }

    @Test
    fun passwordFieldNeverShowsVoiceInput() {
        assertFalse(VoiceInputButtonPolicy.showsVoiceInput(preferenceEnabled = true, passwordField = true))
        assertFalse(VoiceInputButtonPolicy.showsVoiceInput(preferenceEnabled = false, passwordField = true))
    }
}
