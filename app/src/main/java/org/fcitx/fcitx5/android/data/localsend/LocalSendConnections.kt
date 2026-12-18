// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.net.Socket

/** A stopped transport is never reopened. Late workers cannot reach a new session. */
class LocalSendConnections internal constructor() {
    private val active = mutableSetOf<Socket>()
    @Volatile internal var stopped = false
        private set

    internal fun attach(socket: Socket): Boolean {
        synchronized(active) {
            if (!stopped) {
                active.add(socket)
                return true
            }
        }
        runCatching { socket.close() }
        return false
    }

    internal fun detach(socket: Socket) {
        synchronized(active) { active.remove(socket) }
    }

    internal fun stop() {
        val pending = synchronized(active) {
            stopped = true
            active.toList().also { active.clear() }
        }
        pending.forEach { runCatching { it.close() } }
    }
}
