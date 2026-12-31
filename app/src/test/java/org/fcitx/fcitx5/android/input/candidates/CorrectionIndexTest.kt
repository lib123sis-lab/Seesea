// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.junit.Assert.*
import org.junit.Test

class CorrectionIndexTest {
    private fun table() = CorrectionSearch(sequenceOf("杭州\thang'zhou", "杭州市\thang'zhou'shi"))

    @Test fun coldQuerySurvivesPublicationButCancelledEditorDoesNot() = runBlocking {
        val index = CorrectionIndex()
        val stale = async(start = CoroutineStart.UNDISPATCHED) { index.await() }
        val current = async(start = CoroutineStart.UNDISPATCHED) {
            index.await()?.immediateLocation("nizaihangouma", CorrectionPolicy())?.word
        }
        assertFalse(current.isCompleted)
        stale.cancelAndJoin()
        val search = table()
        index.publish(search)
        assertTrue(stale.isCancelled)
        assertEquals("你在杭州吗", current.await())
        assertSame(search, index.await())
    }

    @Test fun timeoutOrFailedInstallDoesNotPoisonLaterLookups() = runBlocking {
        val index = CorrectionIndex()
        assertNull(index.await(1L))
        index.publish(null)
        assertNull(index.await())
        val search = table()
        index.publish(search)
        assertSame(search, index.await())
        index.publish(null)
        assertSame(search, index.await())
    }
}
