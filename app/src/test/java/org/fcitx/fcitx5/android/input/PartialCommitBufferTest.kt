// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PartialCommitBufferTest {
    @Test fun echoDoesNotConsumeAnotherPendingSelection() {
        var cancels = 0
        val buffer = PartialCommitBuffer { cancels++ }
        buffer.markWritten("成", "成long", "long")
        buffer.append("龙")
        assertNull(buffer.consume("成", -1, true))
        assertEquals(0, cancels)
        assertEquals("龙", buffer.take())
        assertEquals(1, cancels)
        assertEquals("", buffer.written)
    }

    @Test fun onlyStripAlreadyWrittenTextFromOneEngineCommit() {
        val buffer = PartialCommitBuffer {}
        assertEquals("long", buffer.remainder("成long", "成"))
        buffer.markWritten("成", "成long", "long")
        assertEquals("龙", buffer.consume("成龙", -1, true))
        assertEquals("成龙", buffer.consume("成龙", -1, true))
        buffer.markWritten("看", "看kan", "kan")
        assertEquals("看", buffer.consume("看", -1, false))
    }

    @Test fun retryPrecedesNewerSelectionsAndMergedPrefixIsConsumedJustOnce() {
        val buffer = PartialCommitBuffer {}
        buffer.append("我")
        val first = buffer.take()
        buffer.append("们")
        buffer.retry(first)
        assertEquals("我们", buffer.pending)
        assertEquals("我们好", buffer.consume("我们好", -1, true))
        assertEquals("", buffer.pending)
        buffer.append("看")
        assertEquals("看看", buffer.consume("看", -1, false))
    }
}
