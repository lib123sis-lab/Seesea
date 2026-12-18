/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceModelEventsTest {

    @Test
    fun listenersAreNotifiedInOrderAndCanBeRemoved() {
        val calls = mutableListOf<String>()
        val first = VoiceModelInstallListener { calls += "first" }
        val second = VoiceModelInstallListener { calls += "second" }
        VoiceModelEvents.addListener(first)
        VoiceModelEvents.addListener(second)
        try {
            VoiceModelEvents.notifyInstalled()
            assertEquals(listOf("first", "second"), calls)

            VoiceModelEvents.removeListener(first)
            VoiceModelEvents.notifyInstalled()
            assertEquals(listOf("first", "second", "second"), calls)
        } finally {
            VoiceModelEvents.removeListener(first)
            VoiceModelEvents.removeListener(second)
        }
    }

    @Test
    fun addingTheSameListenerTwiceNotifiesItOnce() {
        var count = 0
        val listener = VoiceModelInstallListener { count++ }
        VoiceModelEvents.addListener(listener)
        VoiceModelEvents.addListener(listener)
        try {
            VoiceModelEvents.notifyInstalled()
            assertEquals(1, count)
        } finally {
            VoiceModelEvents.removeListener(listener)
        }
    }

    @Test
    fun aThrowingListenerDoesNotBreakTheOthers() {
        val calls = mutableListOf<String>()
        val bad = VoiceModelInstallListener { throw IllegalStateException("boom") }
        val good = VoiceModelInstallListener { calls += "good" }
        VoiceModelEvents.addListener(bad)
        VoiceModelEvents.addListener(good)
        try {
            VoiceModelEvents.notifyInstalled()
            assertEquals(listOf("good"), calls)
        } finally {
            VoiceModelEvents.removeListener(bad)
            VoiceModelEvents.removeListener(good)
        }
    }
}
