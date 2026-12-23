// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import java.lang.ref.WeakReference

/** Reusing the spelling alone is unsafe after cursor moves and editor changes. */
internal class DecodeTicket(
    private val code: String,
    private val lexicon: Int,
    private val session: Long,
    private val edit: Long,
    connection: Any?
) {
    private val editor = WeakReference(connection)
    fun matches(other: DecodeTicket): Boolean {
        val current = editor.get() ?: return false
        return current === other.editor.get() && session == other.session && edit == other.edit &&
            code == other.code && lexicon == other.lexicon
    }
}

/** Compare only long readings that agree up to the final syllable. Never fabricate a selection. */
internal class LongReadingGuard(
    private val code: String,
    private val reading: (String) -> String?,
    private val characters: (String) -> Collection<String>?
) {
    fun stale(word: String): Boolean {
        if (word.length !in 4..24 || word.any { it !in '㐀'..'鿿' }) return false
        val spelling = reading(word) ?: return false
        if (spelling.length !in (code.length - 2) until code.length ||
            !code.startsWith(spelling) || code.substring(spelling.length) !in suffixes) return false
        val prefix = reading(word.dropLast(1)) ?: return false
        if (!spelling.startsWith(prefix) || spelling.length <= prefix.length) return false
        val last = word.takeLast(1)
        val old = characters(spelling.substring(prefix.length)) ?: return false
        if (last !in old) return false
        val current = characters(code.substring(prefix.length)) ?: return false
        return current.isNotEmpty() && last !in current
    }

    // Return source positions, not labels. Duplicate labels can have different engine tickets.
    fun order(words: List<String>, eligible: (Int) -> Boolean, exact: (String) -> Boolean,
              previousCode: String): List<Int>? {
        val front = words.indices.take(32)
        val obsolete = front.filter { i -> eligible(i) && stale(words[i]) }.toSet()
        if (obsolete.isEmpty()) return null
        // The exact continuation can be on the next page during rapid typing.
        // Scan verified alternatives beyond the first page only for a stale head.
        val candidates = if (0 in obsolete) words.indices.take(96) else front
        val winner = candidates.firstOrNull { it !in obsolete && words[it].length >= 4 && exact(words[it]) }
        val keep = words.indices.filter { it !in obsolete }.toMutableList()
        if (keep.isEmpty()) return null
        if (winner == null) {
            // During the hand-off to the next native page keep actual selectable
            // Han prefixes, never a blank strip or an unrelated action as the head.
            if (previousCode.isEmpty() || !code.startsWith(previousCode) ||
                code.removePrefix(previousCode) !in suffixes || reading(words.first()) != previousCode)
                return null
            val prefix = keep.firstOrNull { i ->
                eligible(i) && words[i].isNotEmpty() && words.first().startsWith(words[i])
            } ?: return null
            keep.remove(prefix)
            keep.add(0, prefix)
        } else if (0 in obsolete) {
            keep.remove(winner)
            keep.add(0, winner)
        }
        return keep
    }

    companion object {
        private val suffixes = setOf("n", "g", "ng")
    }
}
