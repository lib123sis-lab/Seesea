/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.ranking.AssociativeSuggestion
import org.fcitx.fcitx5.android.data.ranking.JiebaPos

/** Main-thread ownership and monotonic lifetime for one transient prediction query. */
internal class PredictionWindow {
    data class Ticket(val generation: Long, val owner: Long, val movement: Long, val connection: Any, val started: Long)
    private var generation = 0L
    private var ticket: Ticket? = null
    private var words: List<String> = emptyList()

    fun begin(owner: Long, movement: Long, connection: Any, now: Long): Ticket {
        val next = Ticket(++generation, owner, movement, connection, now)
        ticket = next
        words = emptyList()
        return next
    }

    fun complete(ticket: Ticket, owner: Long, movement: Long, connection: Any?, now: Long, allowed: Boolean, words: List<String>): Boolean {
        if (!valid(ticket, owner, movement, connection, now, allowed)) return false
        this.words = words.filter { it.isNotBlank() }.distinct().take(3)
        return true
    }

    fun current(owner: Long, movement: Long, connection: Any?, now: Long, allowed: Boolean): List<String> {
        val active = ticket ?: return emptyList()
        if (!valid(active, owner, movement, connection, now, allowed)) {
            cancel()
            return emptyList()
        }
        return words
    }

    fun currentTicket(): Ticket? = ticket

    fun canSelect(bound: Ticket?, index: Int, text: String, owner: Long, movement: Long, connection: Any?,
                  now: Long, allowed: Boolean): Boolean =
        bound != null && valid(bound, owner, movement, connection, now, allowed) && words.getOrNull(index) == text

    fun cancel() { generation++; ticket = null; words = emptyList() }

    private fun valid(value: Ticket, owner: Long, movement: Long, connection: Any?, now: Long, allowed: Boolean): Boolean =
        allowed && ticket === value && value.owner == owner && value.movement == movement && value.connection === connection &&
            now >= value.started && now - value.started < LIFETIME_MS
    companion object { const val LIFETIME_MS = 30_000L }
}
