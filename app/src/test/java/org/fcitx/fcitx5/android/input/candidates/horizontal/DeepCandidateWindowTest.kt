package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class DeepCandidateWindowTest {
    @Test fun boundedRequestPreservesGlobalIndexes() {
        val window = DeepCandidateWindow()
        val request = window.requestAt(16)
        assertEquals(16, request.offset)
        assertEquals(16, request.limit)
        assertTrue(window.accept(request, 16))
        assertEquals(16, request.indexAt(0))
        assertEquals(31, request.indexAt(15))
    }

    @Test fun resetRejectsOutstandingResponse() {
        val window = DeepCandidateWindow()
        val request = window.requestAt(16)
        window.reset()
        assertFalse(window.accept(request, 1))
        assertTrue(window.accept(window.requestAt(16), 1))
    }

    @Test fun rejectsOversizedOrNegativeResponse() {
        val window = DeepCandidateWindow()
        val request = window.requestAt(16)
        assertFalse(window.accept(request, 17))
        assertFalse(window.accept(request, -1))
        assertTrue(window.accept(request, 0))
    }

    @Test fun backwardRequestKeepsNativeIndex() {
        val window = DeepCandidateWindow()
        val request = window.requestAt(32)
        assertTrue(window.accept(request, 16))
        assertEquals(32, request.indexAt(0))
        assertEquals(47, request.indexAt(15))
        val previous = window.requestAt(16)
        assertTrue(window.accept(previous, 16))
        assertEquals(31, previous.indexAt(15))
    }

    @Test fun resetRestartsFirstWindowAndInvalidatesOldOne() {
        val window = DeepCandidateWindow()
        val old = window.requestAt(32)
        window.reset()
        assertFalse(window.accept(old, 16))
        assertTrue(window.accept(window.requestAt(16), 16))
    }
}
