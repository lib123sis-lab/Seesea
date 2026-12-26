/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySessionRetentionTest {
    @Test
    fun onlyMatchingLiveDigitResultsCanSkipPublication() {
        assertTrue(NineKeySessionRetention.canReuseStrip("964", "964", true, false))
        assertFalse(NineKeySessionRetention.canReuseStrip("964", "964", false, false))
        assertFalse(NineKeySessionRetention.canReuseStrip("964", "96", true, false))
        assertFalse(NineKeySessionRetention.canReuseStrip("964", null, false, false))
        assertFalse(NineKeySessionRetention.canReuseStrip("964", "964", true, true))
    }


    @Test
    fun `real session boundaries clear the digit run`() {
        assertTrue(NineKeySessionRetention.clearsSession(NineKeySessionRetention.Event.NewSession))
        assertTrue(NineKeySessionRetention.clearsSession(NineKeySessionRetention.Event.Commit))
        assertTrue(
            NineKeySessionRetention.clearsSession(NineKeySessionRetention.Event.EngineSelection)
        )
    }

    @Test
    fun `window changes clear when the keyboard is not moving to the expanded window`() {
        assertTrue(NineKeySessionRetention.clearsSession(NineKeySessionRetention.Event.WindowAttach))
        assertTrue(NineKeySessionRetention.clearsSession(NineKeySessionRetention.Event.WindowDetach))
    }

    @Test
    fun `expand collapse round trip keeps the digit run`() {
        assertFalse(
            NineKeySessionRetention.clearsSession(
                NineKeySessionRetention.Event.WindowDetach, keepAcrossWindowSwitch = true
            )
        )
        assertFalse(
            NineKeySessionRetention.clearsSession(
                NineKeySessionRetention.Event.WindowAttach, keepAcrossWindowSwitch = true
            )
        )
    }

    @Test
    fun `keeping the run across a window switch never blocks a new session`() {
        assertTrue(
            NineKeySessionRetention.clearsSession(
                NineKeySessionRetention.Event.NewSession, keepAcrossWindowSwitch = true
            )
        )
    }
}
