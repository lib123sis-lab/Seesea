/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.inline

import java.util.concurrent.atomic.AtomicLong

/** Generation and editor identity for asynchronous inline content. */
internal class InlineRenderGeneration {
    private val revision = AtomicLong()
    class Ticket internal constructor(internal val revision: Long, internal val session: Long, internal val connection: Any)

    fun begin(session: Long, connection: Any): Ticket = Ticket(revision.incrementAndGet(), session, connection)
    fun invalidate() { revision.incrementAndGet() }
    fun accepts(ticket: Ticket, session: Long, connection: Any?): Boolean =
        ticket.revision == revision.get() && ticket.session == session && ticket.connection === connection
}
