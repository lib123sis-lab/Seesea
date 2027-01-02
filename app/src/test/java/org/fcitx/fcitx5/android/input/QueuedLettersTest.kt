// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.*
import org.junit.Test

class QueuedLettersTest {
    @Test fun overlappingThumbsAndDeletesDrainInPressOrderAcrossBatchBoundaries() {
        val input = "zigzszeizhezhuwoquyiqishenghuo"
        for (rate in listOf(6, 10, 15)) {
            val presses = org.fcitx.fcitx5.android.input.keyboard.TypingPressOrder()
            val batches = ArrayDeque<QueuedLetters.Batch<Char>>()
            val expected = StringBuilder()
            val seen = StringBuilder()
            fun drainOne() {
                val batch = batches.removeFirst()
                if (q.canDispatch(batch)) drain(batch).forEach(seen::append)
                q.finish(batch)
            }
            var time = 0
            repeat(1800) { pair ->
                val a = presses.begin()
                val b = presses.begin()
                val first = input[2 * pair % input.length]
                val second = input[(2 * pair + 1) % input.length]
                expected.append(first).append(second)
                fun emit(c: Char) { q.offer(1, editor, 0, c)?.let(batches::addLast) }
                if (pair % 2 == 0) b.finish { emit(second) }
                a.finish { emit(first) }
                b.finish { emit(second) }
                if (pair % 7 == 0) {
                    assertTrue(q.erase(1, editor, 0) { it == second })
                    expected.deleteCharAt(expected.lastIndex)
                }
                time += 2000 / rate
                if (time >= 1000) {
                    if (batches.isNotEmpty()) drainOne()
                    time -= 1000
                }
            }
            while (batches.isNotEmpty()) drainOne()
            assertEquals(expected.toString(), seen.toString())
            assertFalse(q.waiting(1, editor))
        }
    }

    @Test fun staleRunsAreRetiredBeforeTheyReachTheDispatcher() {
        val letters = QueuedLetters<Char>()
        val editor = Any()
        val old = letters.offer(1,editor,0,'a')!!
        val newer = letters.offer(2,editor,0,'b')!!
        assertFalse(letters.canDispatch(old))
        assertTrue(letters.canDispatch(newer))
        // Revoking dispatch does not destroy the contents of a previously claimed batch.
        assertEquals('a', letters.take(old))
        assertEquals('b', letters.take(newer))
    }

    @Test fun inlinePrefixOwnsOnlyTheEndOfAnUnselectedSpelling() {
        fun eligible(a: Int, b: Int, end: Int?, inline: String) =
            QueuedLetters.atTypingEnd(a, b, end, inline, "yigeren")
        assertTrue(eligible(0, 0, null, ""))
        assertTrue(eligible(8, 8, 8, "yi ge"))
        assertFalse(eligible(7, 8, 8, "yi ge"))
        assertFalse(eligible(7, 7, 8, "yi ge"))
        assertFalse(eligible(2, 2, null, ""))
        assertFalse(eligible(8, 8, 8, "yi gu"))
        assertFalse(eligible(8, 8, 8, "一个"))
        assertFalse(eligible(8, 8, 8, "yi ge ren"))
        assertFalse(eligible(8, 8, 8, "yi'ge"))
    }

    private val q = QueuedLetters<Char>()
    private val editor = Any()
    private fun drain(run: QueuedLetters.Batch<Char>) = generateSequence { q.take(run) }.toList()

    @Test fun everyStationaryBackspaceEditsThePreviewJustOnceDespiteALaggingPanel() {
        val versions = EditorRevisions()
        val original = "mingtianjian"
        var preview = original
        val runs = original.mapNotNull {
            versions.keyDispatched()
            q.offer(1, editor, 0, it)
        }
        repeat(original.length) {
            val previous = versions.key
            assertFalse(versions.keyDispatched(backspaceDown = true))
            val preserve = versions.keyDispatched(stationaryUp = true)
            if (!preserve) preview = original
            versions.keyDispatched()
            assertTrue(versions.tapImmediatelyAfter(previous))
            assertEquals(previous + 3, versions.key)
            assertTrue(q.erase(1, editor, 0) { it == preview.last() })
            preview = preview.dropLast(1)
        }
        assertEquals("", preview)
        assertFalse(q.waiting(1, editor))
        assertEquals(emptyList<Char>(), runs.flatMap(::drain))
    }

    @Test fun cancelledSwipedAndInterruptedPressesCannotEraseThePreviousLetter() {
        val versions = EditorRevisions()
        versions.keyDispatched()
        for (interrupt in 0..4) {
            val previous = versions.key
            versions.keyDispatched(backspaceDown = interrupt != 0)
            when (interrupt) {
                1 -> versions.cursorChanged()
                2 -> versions.editorChanged()
                3 -> versions.keyDispatched()
            }
            assertFalse(versions.keyDispatched(stationaryUp = interrupt != 4))
            versions.keyDispatched()
            assertFalse(versions.tapImmediatelyAfter(previous))
        }
    }

    @Test fun erasingAWaitingTailCannotHideAnInFlightPrefix() {
        val runs = "abcdefghi".mapNotNull { q.offer(1, editor, 0, it) }
        drain(runs.first())
        assertTrue(q.erase(1, editor, 0) { it == 'i' })
        assertTrue(q.waiting(1, editor))
        q.finish(runs.first())
        assertFalse(q.waiting(1, editor))
    }
    @Test fun coldEraseAcrossBatchesDoesNotReplayTwoOldSearches() {
        val jobs = mutableListOf<QueuedLetters.Batch<Char>>()
        fun type(code: String) { jobs += code.mapNotNull { q.offer(1, editor, 0, it) } }
        for (code in listOf("yiqishenghuo", "hewei")) {
            type(code)
            for (key in code.reversed()) assertTrue(q.erase(1, editor, 0) { it == key })
            assertFalse(q.waiting(1, editor))
            assertFalse(q.erase(1, editor, 0) { true })
        }
        type("baicubao")
        assertEquals("baicubao", jobs.flatMap(::drain).joinToString(""))
    }
    @Test fun onlyUnclaimedMatchingTailCanBeErased() {
        val jobs = "abcdefghij".mapNotNull { q.offer(1, editor, 0, it) }
        val native = drain(jobs.first())
        assertFalse(q.erase(2, editor, 0) { true })
        assertFalse(q.erase(1, Any(), 0) { true })
        assertFalse(q.erase(1, editor, 1) { true })
        assertFalse(q.erase(1, editor, 0) { it == 'z' })
        repeat(2) { assertTrue(q.erase(1, editor, 0) { true }) }
        assertFalse(q.erase(1, editor, 0) { true })
        assertEquals("abcdefgh", native.joinToString(""))
        val next = q.offer(1, editor, 0, 'k')!!
        q.barrier()
        assertFalse(q.erase(1, editor, 0) { true })
        assertEquals(listOf('k'), drain(next))
    }
    @Test fun noDebounceNoReorderAndNoDroppedRepeats() {
        val text = "ziizgzszeizhezhuuuuyi"
        val jobs = text.mapNotNull { q.offer(4, editor, 8, it) }
        val sent = jobs.map(::drain)
        assertEquals(listOf(8, 8, 5), sent.map { it.size })
        assertEquals(text, sent.flatten().joinToString(""))
        val immediate = q.offer(4, editor, 8, 'x')!!
        assertEquals(listOf('x'), drain(immediate))
        assertNotNull(q.offer(4, editor, 8, 'y'))
    }
    @Test fun editsConnectionsAndSessionsAreBarriers() {
        val a = q.offer(1, editor, 3, 'a')!!
        q.barrier()
        val b = q.offer(1, editor, 3, 'b')!!
        val c = q.offer(1, editor, 4, 'c')!!
        val d = q.offer(2, editor, 4, 'd')!!
        val second = Any()
        val e = q.offer(2, second, 4, 'e')!!
        assertEquals(listOf('a'), drain(a))
        assertNull(q.offer(2, second, 4, 'f'))
        assertEquals("bcdef", listOf(b,c,d,e).flatMap(::drain).joinToString(""))
    }
    @Test fun anOldCompletionCannotReleaseANewerPreview() {
        val old = q.offer(1, editor, 0, 'a')!!
        drain(old)
        val recent = q.offer(1, editor, 0, 'b')!!
        q.finish(old)
        assertTrue(q.waiting(1, editor))
        assertFalse(q.waiting(1, Any()))
        assertFalse(q.waiting(2, editor))
        q.barrier()
        assertTrue(q.waiting(1, editor))
        q.finish(recent)
        assertFalse(q.waiting(1, editor))
    }
    @Test fun clearBetweenDownAndDispatchSupersedesBothClaimedAndWaitingLetters() {
        val versions = EditorRevisions()
        val first = q.offer(versions.session, editor, versions.movement, 'n')!!
        val claimed = drain(first)
        val second = q.offer(versions.session, editor, versions.movement, 'i')!!
        versions.editorChanged()
        versions.cursorChanged()
        q.barrier()
        val clearSession = versions.session
        val next = "hao".mapNotNull {
            versions.keyDispatched()
            q.offer(versions.session, editor, versions.movement, it)
        }
        assertEquals(listOf('n'), claimed)
        assertFalse(q.waiting(first.session, editor))
        assertEquals(clearSession, versions.session)
        val consumed = (listOf(first, second) + next)
            .filter { it.session == versions.session && it.editor === editor }
            .flatMap(::drain).joinToString("")
        assertEquals("hao", consumed)
    }

    @Test fun claimingAndAppendingCannotRace() {
        repeat(120) {
            val a = q.offer(3, editor, 2, 'a')!!
            var letters: List<Char> = emptyList()
            val worker = Thread { letters = drain(a) }.apply { start() }
            val b = q.offer(3, editor, 2, 'b')
            worker.join()
            assertEquals(listOf('a','b'), letters + b?.let(::drain).orEmpty())
        }
    }

    @Test fun cancellationCanReachUnsentSuffixButNeverAnInFlightKey() {
        val runs = "ziranpinyin".mapNotNull { q.offer(1, editor, 3, it) }
        assertEquals('z', q.take(runs.first()))
        for (key in "iranpinyin".reversed()) assertTrue(q.erase(1, editor, 3) { it == key })
        assertFalse(q.erase(1, editor, 3) { true })
        assertTrue(q.waiting(1, editor))
        val next = q.offer(1, editor, 3, 'a')!!
        assertEquals("a", (runs + next).flatMap(::drain).joinToString(""))
        (runs + next).forEach(q::finish)
        assertFalse(q.waiting(1, editor))
    }

    @Test fun aDeleteBurstKeepsItsOwnPreviewAcrossEmptyLetterRuns() {
        val prefix = q.offer(4, editor, 0, 'n')!!
        val deletes = List(7) { q.backspace(4, editor) }
        assertFalse(q.erase(4, editor, 0) { true })
        val cancelled = q.offer(4, editor, 0, 'j')!!
        assertTrue(q.erase(4, editor, 0) { it == 'j' })
        assertEquals("n", drain(prefix).joinToString(""))
        q.finish(prefix)
        q.finish(cancelled)
        deletes.dropLast(1).forEach(q::finish)
        assertTrue(q.waiting(4, editor))
        assertFalse(q.waiting(5, editor))
        assertFalse(q.waiting(4, Any()))
        q.finish(deletes.last())
        assertFalse(q.waiting(4, editor))
    }

    @Test fun aBusyConsumerDoesNotLetNewLettersExtendItsTurnWithoutLimit() {
        val run = "abc".mapNotNull { q.offer(1, editor, 0, it) }.single()
        for (key in "defgh") {
            assertNotNull(q.take(run))
            assertNull(q.offer(1, editor, 0, key))
        }
        val later = q.offer(1, editor, 0, 'i')!!
        assertEquals("fgh", drain(run).joinToString(""))
        assertEquals(listOf('i'), drain(later))
    }
}
