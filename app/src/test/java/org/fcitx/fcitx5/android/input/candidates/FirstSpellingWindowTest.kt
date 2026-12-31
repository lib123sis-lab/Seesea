// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class FirstSpellingWindowTest {
    @Test fun nativeLoadHasABoundedHeadStartUnlessTypingOrReady() = kotlinx.coroutines.runBlocking {
        val window = FirstSpellingWindow()
        assertEquals(false, window.waitForCore(1))
        window.onInput(100L)
        assertEquals(true, window.waitForCore(0))
        val ready = FirstSpellingWindow()
        ready.onEngineReady()
        assertEquals(true, ready.waitForCore(0))
        ready.onInput(200L)
        assertEquals(true, ready.waitForCore(0))
    }

    @Test fun overloadedIndexingDefersOnlyOptionalWorkWithinABoundedWindow() {
        val window = FirstSpellingWindow()
        assertEquals(650L, window.coreBudget(0L))
        assertEquals(650L, window.coreBudget(649L))
        assertEquals(1300L, window.coreBudget(650L))
        assertEquals(1300L, window.coreBudget(Long.MAX_VALUE))
    }

    @Test fun repeatedPressureCannotStarveARebuildOrInterruptAnActiveSpelling() {
        val window = FirstSpellingWindow()
        assertEquals(0L, window.afterTrimDelay(100L, 100L))
        window.onInput(150L)
        assertEquals(350L, window.afterTrimDelay(100L, 150L))
        window.onInput(2_090L)
        assertEquals(10L, window.afterTrimDelay(100L, 2_090L))
        assertEquals(0L, window.afterTrimDelay(100L, 2_100L))
        assertEquals(0L, window.afterTrimDelay(3_000L, 3_000L))
    }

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

    @Test fun leaveTimeForTheEditorToAttachBeforeTheFirstSpelling() {
        val window = FirstSpellingWindow()
        assertEquals(1_100L, window.remaining(1_000L, 1_900L))
        assertEquals(0L, window.remaining(1_000L, 3_000L))
        window.onInput(2_940L)
        assertEquals(840L, window.remaining(1_000L, 3_000L))
        assertEquals(0L, window.remaining(1_000L, 3_840L))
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
