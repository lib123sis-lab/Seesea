// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** A recorder may finish after the next panel has already opened. Never revive its model. */
internal class IdleSlot<T : Any> {
    private var generation = 0L
    private var item: T? = null

    @Synchronized fun epochIfEmpty(): Long? = generation.takeIf { item == null }

    @Synchronized fun claim(): Pair<Long,T?> {
        val pending = item
        item = null
        return ++generation to pending
    }

    @Synchronized fun offer(id: Long, value: T): Boolean {
        if (id != generation || item != null) return false
        item = value
        return true
    }

    @Synchronized fun expire(id: Long): T? =
        if (generation == id) claim().second else null
}
