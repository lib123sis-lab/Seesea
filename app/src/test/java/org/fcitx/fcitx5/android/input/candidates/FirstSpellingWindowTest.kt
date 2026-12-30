// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class FirstSpellingWindowTest {
    @Test fun useActualReadyTimeEvenIfOtherWarmupStagesFinishedLate() {
        val window = FirstSpellingWindow()
        window.onInput(20L)
        assertEquals(900L, window.remaining(1_000L, 1_000L))
        assertEquals(0L, window.remaining(1_000L, 2_500L))
    }

    @Test fun secondaryDictionariesOnlyYieldForRecentKeysAndShareOneDeadline() {
        val window = FirstSpellingWindow()
        assertEquals(0L, window.secondaryDelay(1_000L, 1_000L))
        window.onInput(980L)
        assertEquals(280L, window.secondaryDelay(1_000L, 1_000L))
        assertEquals(0L, window.secondaryDelay(1_000L, 1_280L))
        window.onInput(2_480L)
        assertEquals(20L, window.secondaryDelay(1_000L, 2_480L))
        window.onInput(2_501L)
        assertEquals(0L, window.secondaryDelay(1_000L, 2_501L))
    }

    @Test fun realInputRenewsOnlyTheQuietPeriod() {
        val window = FirstSpellingWindow()
        window.onInput(1_820L)
        assertEquals(820L, window.remaining(1_000L, 1_900L))
        assertEquals(0L, window.remaining(1_000L, 2_720L))
        window.onInput(5_950L)
        assertEquals(50L, window.remaining(1_000L, 5_950L))
        window.onInput(6_001L)
        assertEquals(0L, window.remaining(1_000L, 6_001L))
    }
}
