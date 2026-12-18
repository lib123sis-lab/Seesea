// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

/**
 * Serializes keyboard session events (start/commit/reset) so async engine work cannot interleave
 * with a newer session. Processing is intentionally synchronous and allocation free.
 */
class SessionMailbox {

    sealed interface Message {
        data class Start(val sessionId: Long) : Message
        data class Commit(val text: String) : Message
        data object Reset : Message
        data class End(val sessionId: Long) : Message
    }

    private val queue = ArrayDeque<Message>()

    fun post(message: Message) {
        if (message is Message.Start) queue.clear()
        queue.addLast(message)
    }

    fun poll(): Message? = queue.removeFirstOrNull()

    fun clear() = queue.clear()

    val size: Int get() = queue.size
}