// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.TapSequence

class TypingPressOrderTest {
    @Test fun tenThousandOverlappingTapsRespectPressOrder() {
        val order = TypingPressOrder()
        val source = "zizhezhugzszeij".repeat(667).take(10000)
        val out = StringBuilder()
        val random = kotlin.random.Random(1752)
        var index = 0
        while (index < source.length) {
            order.startGesture()
            val burst = source.substring(index, minOf(index + random.nextInt(1, 6), source.length))
            val reservations = burst.map { order.begin() }
            for (i in burst.indices.shuffled(random)) reservations[i].finish { out.append(burst[i]) }
            index += burst.length
        }
        assertEquals(source, out.toString())
    }

    private class MultiTaps(vararg counts: Int) {
        val queue = TypingPressOrder()
        val result = StringBuilder()
        val key = Any()
        val sequence = TapSequence(counts.associate { KeyGesture.taps(it) to KeyBinding.Text("x") })
        var session = 1
        private var time = 0L

        fun tap(char: Char = 'a', gap: Long = 70L): Runnable? {
            val editor = session
            time += gap
            queue.startGesture()
            queue.beforeDown(key)
            return queue.begin().customTap(key, time, TapSequence.INTERVAL_MS, { session == editor },
                { result.append(char) }, { result.append("[").append(it.tapCount).append("]") }, sequence)
        }
    }

    @Test fun ordinaryJIsImmediateAndCustomizedJFlushesBeforeTheNextLetter() {
        with(MultiTaps()) {
            assertEquals(null, tap('j'))
            assertEquals("j", result.toString())
        }
        with(MultiTaps(2)) {
            val timer = requireNotNull(tap('j'))
            assertEquals("", result.toString())
            queue.beforeDown(Any())
            queue.begin().finish { result.append('i') }
            timer.run()
            assertEquals("ji", result.toString())
        }
    }

    @Test fun configuredDoubleDoesNotPreemptTripleAndStaleTimersCannotFlushIt() = with(MultiTaps(2, 3)) {
        val first = requireNotNull(tap())
        val second = requireNotNull(tap())
        first.run()
        assertEquals("", result.toString())
        assertEquals(null, tap())
        second.run()
        assertEquals("[3]", result.toString())
        tap()
        requireNotNull(tap()).run()
        assertEquals("[3][2]", result.toString())
    }

    @Test fun onlyTripleReplaysTwoTapsInOrderBeforeTheNextLetter() = with(MultiTaps(3)) {
        tap('x')
        val delayed = requireNotNull(tap('y'))
        queue.startGesture()
        queue.beforeDown(Any())
        queue.begin().finish { result.append('z') }
        delayed.run()
        assertEquals("xyz", result.toString())
    }

    @Test fun shorterPrefixesFlushOnHoldOrFlickAndDoNotJoinTheNextRun() = with(MultiTaps(2, 5, 17)) {
        repeat(6) { tap(('a'.code + it).toChar()) }
        queue.beforeNonTap(key)
        assertEquals("[5]f", result.toString())
        repeat(16) { tap() }
        assertEquals("[5]f", result.toString())
        assertEquals(null, tap())
        assertEquals("[5]f[17]", result.toString())
    }

    @Test fun cancelledExpiredOrReplacedSequencesNeverCountTowardANewEditor() = with(MultiTaps(3)) {
        tap()
        val aborted = requireNotNull(tap())
        queue.clear()
        requireNotNull(tap('b'))
        aborted.run()
        session++
        tap('c')
        val late = requireNotNull(tap('d', gap = 261))
        assertEquals("c", result.toString())
        late.run()
        assertEquals("cd", result.toString())
    }

    @Test fun sameKeyOverlapPreservesBothUpsAndThreeLettersWithoutATimer() {
        for (primaryFirst in listOf(false, true)) {
            for (word in listOf("nn", "aaa", "222")) {
                val queue = TypingPressOrder()
                val result = StringBuilder()
                val first = queue.begin()
                val group = queue.RepeatedKey { _, _ -> result.append(word.first()) }
                for (id in 1 until word.length) group.down(id, 30f, 35f, id * 22L)
                if (primaryFirst) first.finish { result.append(word.first()) }
                for (id in word.lastIndex downTo 1) {
                    group.up(id, 30f, 35f, 80L, 250L, true)
                }
                if (!primaryFirst) {
                    assertEquals("", result.toString())
                    first.finish { result.append(word.first()) }
                }
                assertEquals(word, result.toString())
            }
        }
    }

    @Test fun aHeldOrSwipedOwnerCancelsItsExtraContactsEvenWhenTheyLiftedFirst() {
        val queue = TypingPressOrder()
        val result = StringBuilder()
        val first = queue.begin()
        val group = queue.RepeatedKey { _, _ -> result.append('n') }
        group.down(1, 0f, 0f, 22L)
        group.down(2, 0f, 0f, 44L)
        group.up(1, 0f, 0f, 68L, 250L, true)
        group.cancel()
        first.finish { result.append('*') }
        group.up(2, 0f, 0f, 90L, 250L, true)
        queue.begin().finish { result.append('x') }
        assertEquals("*x", result.toString())
    }

    @Test fun repeatedLettersRemainOrderedWithOtherKeysAndSkipUnintendedExtraContacts() {
        val queue = TypingPressOrder()
        val result = StringBuilder()
        val first = queue.begin()
        val group = queue.RepeatedKey { _, _ -> result.append('a') }
        group.down(1, 2f, 3f, 22L)
        queue.begin().finish { result.append('b') }
        group.down(2, 0f, 0f, 50L)
        group.move(2, 60f, -1f, 10f)
        group.down(3, 0f, 0f, 60L)
        group.down(4, 0f, 0f, 65L)
        group.up(1, 2f, 3f, 80L, 250L, true)
        group.up(2, 0f, 0f, 81L, 250L, true)
        group.up(3, 0f, 0f, 82L, 250L, false)
        group.up(4, 0f, 0f, 410L, 250L, true)
        first.finish { result.append('a') }
        assertEquals("aab", result.toString())
    }

    @Test fun everyReleaseOrderPreservesTwoThumbTyping() {
        for (word in listOf("zi", "gzs", "zei", "zhe", "zhu", "aaa", "946")) {
            for (order in permutations(word.indices.toList())) {
                val taps = TypingPressOrder()
                val out = StringBuilder()
                val pressed = word.map { taps.begin() }
                order.forEach { i -> pressed[i].finish { out.append(word[i]) } }
                assertEquals("release order $order", word, out.toString())
            }
        }
    }

    @Test fun ordinaryTapIsImmediateAndOverlappingRepressDoesNotReplaceAPreviousTap() {
        val taps = TypingPressOrder()
        val out = StringBuilder()
        taps.begin().finish { out.append('g') }
        assertEquals("g", out.toString())
        val first = taps.begin()
        taps.begin().finish { out.append('s') }
        taps.begin().finish { out.append('s') }
        assertEquals("g", out.toString())
        first.finish { out.append('z') }
        first.finish { out.append('z') }
        assertEquals("gzss", out.toString())
    }

    @Test fun skippedPressUnblocksFollowingTapsButWindowCancellationDropsThem() {
        val taps = TypingPressOrder()
        val out = StringBuilder()
        val swipe = taps.begin()
        taps.begin().finish { out.append('a') }
        swipe.finish()
        assertEquals("a", out.toString())
        val stale = taps.begin()
        taps.begin().finish { out.append('b') }
        taps.clear()
        stale.finish { out.append('c') }
        taps.begin().finish { out.append('d') }
        assertEquals("ad", out.toString())
    }

    private class Taps {
        val queue = TypingPressOrder()
        val result = StringBuilder()
        val key = Any()
        var session = 1

        fun custom(up: Long = 0, press: TypingPressOrder.Press = queue.begin()): Runnable? {
            val owner = session
            return press.customTap(key, up, 300, { session == owner },
                { result.append('z') }, { result.append('*') })
        }
    }

    @Test fun customSingleCommitsBeforeTheNextKeyEvenIfItsTimerRunsLater() = with(Taps()) {
        val delayed = requireNotNull(custom())
        queue.startGesture()
        queue.beforeDown(Any())
        assertEquals("z", result.toString())
        queue.begin().finish { result.append('i') }
        delayed.run()
        assertEquals("zi", result.toString())
    }

    @Test fun secondTapOnTheSameKeyReplacesBothSinglesOnce() = with(Taps()) {
        val delayed = requireNotNull(custom())
        queue.startGesture()
        queue.beforeDown(key)
        assertEquals(null, custom(200))
        delayed.run()
        assertEquals("*", result.toString())
    }

    @Test fun timeoutAndDoubleTapCannotCrossEditorOrCancellation() = with(Taps()) {
        val stale = requireNotNull(custom())
        session++
        queue.startGesture()
        queue.beforeDown(key)
        val next = requireNotNull(custom(100))
        stale.run()
        assertEquals("", result.toString())
        next.run()
        assertEquals("z", result.toString())
        val cancelled = requireNotNull(custom(500))
        queue.clear()
        cancelled.run()
        assertEquals("z", result.toString())
    }

    @Test fun overlappingCustomPressesAndSkippedGesturesDoNotInvertTaps() = with(Taps()) {
        val first = queue.begin()
        val second = queue.begin()
        val pending = requireNotNull(custom(10, second))
        first.finish() // swipe or long press consumed the first key
        pending.run()
        val overlap = queue.begin()
        queue.begin().finish { result.append('i') }
        assertEquals(null, custom(400, overlap))
        assertEquals("zzi", result.toString())
    }

    private fun permutations(ids: List<Int>): List<List<Int>> =
        if (ids.size == 1) listOf(ids)
        else ids.flatMap { id -> permutations(ids - id).map { listOf(id) + it } }
}
