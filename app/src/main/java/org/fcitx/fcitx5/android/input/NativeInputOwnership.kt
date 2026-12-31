// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxEvent
import java.lang.ref.WeakReference
import org.fcitx.fcitx5.android.input.keyboard.EnglishLatinWidth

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

    /** Called from the serial engine queue, before deactivation. Queue behind client preedits
     * already sent to the editor. Finishing a prefix inline would append the delayed full word.
     */
    suspend fun finishQueuedEnglish(
        editor: CoroutineDispatcher = Dispatchers.Main,
        current: () -> Boolean,
        finish: () -> String?
    ): String? = withContext(editor) { if (current()) finish() else null }

    private object FinishedEnglish
    private val retained = ThreadLocal<String?>()

    /** Tag only synchronous echoes of an already retained word during native deactivation.
     * The event queue retains no text in the tag. Draft replay and new keystrokes run outside it.
     */
    suspend fun <T> finishingEnglish(word: String?, block: suspend () -> T): T =
        if (word.isNullOrEmpty()) block() else withContext(retained.asContextElement(word)) { block() }

    fun capture(event: FcitxEvent<*>) {
        val word = when (event) {
            is FcitxEvent.CommitStringEvent, is FcitxEvent.ClientPreeditEvent -> retained.get()
            else -> null
        }
        val echo = word != null && when (event) {
            is FcitxEvent.CommitStringEvent -> EnglishLatinWidth.normalize(event.data.text) == word
            is FcitxEvent.ClientPreeditEvent -> EnglishLatinWidth.normalize(event.data.toString()) == word
            else -> false
        }
        event.inputOrigin = if (echo) FinishedEnglish else current.get()
    }

    /** Unattributed callbacks are preserved; no ownership is inferred for them. */
    fun accepts(event: FcitxEvent<*>, service: Any, session: Long, connection: Any?): Boolean {
        if (event.inputOrigin === FinishedEnglish) return false
        val owner = event.inputOrigin as? Owner ?: return true
        return owner.service === service && owner.session == session && owner.matchesConnection(connection)
    }
}
