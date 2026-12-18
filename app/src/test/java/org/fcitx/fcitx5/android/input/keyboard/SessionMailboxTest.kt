// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMailboxTest {

    @Test
    fun messagesAreFifo() {
        val mailbox = SessionMailbox()
        mailbox.post(SessionMailbox.Message.Start(1))
        mailbox.post(SessionMailbox.Message.Commit("你好"))
        mailbox.post(SessionMailbox.Message.Reset)
        assertEquals(SessionMailbox.Message.Start(1), mailbox.poll())
        assertEquals(SessionMailbox.Message.Commit("你好"), mailbox.poll())
        assertEquals(SessionMailbox.Message.Reset, mailbox.poll())
        assertNull(mailbox.poll())
    }

    @Test
    fun newSessionDropsStaleWork() {
        val mailbox = SessionMailbox()
        mailbox.post(SessionMailbox.Message.Commit("旧"))
        mailbox.post(SessionMailbox.Message.Reset)
        mailbox.post(SessionMailbox.Message.Start(2))
        assertEquals(SessionMailbox.Message.Start(2), mailbox.poll())
        assertEquals(0, mailbox.size)
    }

    @Test
    fun endIsQueuedInOrder() {
        val mailbox = SessionMailbox()
        mailbox.post(SessionMailbox.Message.Start(3))
        mailbox.post(SessionMailbox.Message.End(3))
        mailbox.poll()
        assertEquals(SessionMailbox.Message.End(3), mailbox.poll())
    }
}