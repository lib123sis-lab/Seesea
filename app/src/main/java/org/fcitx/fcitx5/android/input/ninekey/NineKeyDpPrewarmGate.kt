/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

/** Coordinates the view's first rendered frame with a single background warmup per lexicon. */
internal class NineKeyDpPrewarmGate {
    class Ticket internal constructor(val generation: Int)

    private var attachment = 0
    private var frameReady = false
    private var pending: Ticket? = null
    private var warmedGeneration: Int? = null

    @Synchronized fun newAttachment(): Int {
        frameReady = false
        pending = null
        return ++attachment
    }

    @Synchronized fun frameCommitted(id: Int): Boolean {
        if (id != attachment || frameReady) return false
        frameReady = true
        return true
    }

    @Synchronized fun reserve(generation: Int): Ticket? {
        if (!frameReady || warmedGeneration == generation || pending?.generation == generation) return null
        return Ticket(generation).also { pending = it }
    }

    @Synchronized fun begin(ticket: Ticket, currentGeneration: Int): Boolean {
        if (pending !== ticket) return false
        pending = null
        if (ticket.generation != currentGeneration) return false
        warmedGeneration = currentGeneration
        return true
    }

    @Synchronized fun cancelPending() {
        pending = null
    }
}
