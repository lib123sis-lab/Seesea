/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */
package org.fcitx.fcitx5.android.input.bar

/**
 * 「隐藏工具栏-显示语音输入按钮」: decides whether the bar's right-hand navigation key doubles as
 * the voice input key.
 *
 * The toolbar is not always on screen (it can be hidden, and the candidate page replaces the bar
 * entirely for the whole composition), so the bar itself has to carry the voice entry. The switch
 * in 设置 → 工具栏 → 显示语音输入按钮 is the user's opt-out, and password fields never show it.
 */
internal object VoiceInputButtonPolicy {

    fun showsVoiceInput(preferenceEnabled: Boolean, passwordField: Boolean): Boolean =
        preferenceEnabled && !passwordField
}
