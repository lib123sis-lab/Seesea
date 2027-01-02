// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard.Rule
import org.junit.Assert.assertEquals
import org.junit.Test

class CompactRulesTest {
    @Test fun onlyTheDefaultRuleFollowsTheSmallWindowSetting() {
        val flags = listOf(false, true)
        for (global in flags) for (window in flags) {
            val expected = mapOf(
                Rule.DEFAULT to (global && window),
                Rule.ALWAYS to true,
                Rule.WINDOW_ONLY to window,
                Rule.NEVER to false
            )
            for ((rule, floating) in expected) assertEquals(
                "rule=$rule defaultWindow=$global isWindow=$window",
                floating, CompactKeyboard.shouldFloat(rule, global, window))
        }
    }

    @Test fun configuredAppTemporarilyFloatsAfterLeavingTheFloatingLayout() {
        val session = CompactKeyboardSession()
        for (size in CompactKeyboard.Mode.entries.filter { it != CompactKeyboard.Mode.FLOATING }) {
            session.start("game", false, size, CompactKeyboard.shouldFloat(Rule.ALWAYS, false, false))
            assertEquals(CompactKeyboard.Mode.FLOATING, session.mode)
            session.start("notes", false, size, CompactKeyboard.shouldFloat(Rule.DEFAULT, false, false))
            assertEquals(size, session.mode)
        }
    }
}
