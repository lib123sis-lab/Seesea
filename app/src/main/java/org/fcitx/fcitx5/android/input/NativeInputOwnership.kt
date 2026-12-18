// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxEvent
import java.lang.ref.WeakReference

/** Tags synchronous native callbacks produced by an owned engine operation. */
internal object NativeInputOwnership {
    class Owner(val service: Any, val session: Long, connection: Any?) {
        // Native/UI event queues may outlive an editor; do not retain its connection.
        private val noConnection = connection == null
        private val connectionRef = connection?.let { WeakReference(it) }
        fun matchesConnection(current: Any?): Boolean =
            if (noConnection) current == null else current != null && connectionRef?.get() === current
    }

    private val current = ThreadLocal<Owner?>()

    suspend fun <T> inScope(owner: Owner, block: suspend () -> T): T =
        withContext(current.asContextElement(owner)) { block() }

    fun capture(event: FcitxEvent<*>) { event.inputOrigin = current.get() }

    /** Unattributed callbacks are preserved; no ownership is inferred for them. */
    fun accepts(event: FcitxEvent<*>, service: Any, session: Long, connection: Any?): Boolean {
        val owner = event.inputOrigin as? Owner ?: return true
        return owner.service === service && owner.session == session && owner.matchesConnection(connection)
    }
}
