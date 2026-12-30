// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** A correction consumes the whole spelling, even if the engine offers the same text as a prefix. */
internal object CorrectionBackup {
    // Only a uniquely attested city missing its initial pair is eligible. Retain a
    // complete question, a literal prefix or another question anywhere on the page.
    fun brokenQuestion(words: Array<String>, answer: String): Boolean {
        val head = words.firstOrNull() ?: return false
        if (head.length < 3 || head.any { it !in '㐀'..'鿿' } || answer.startsWith(head)) return false
        return words.none { it != answer && it.length >= 3 && it.last() in "吗嗎呢么麼" }
    }

    fun place(
        words: Array<String>, ids: IntArray, word: String, ticket: Int, placeholder: Int,
        needsLiteral: Boolean, slot: Int = 1, protected: (String, Int) -> Boolean
    ): Pair<Array<String>, IntArray>? {
        if (words.size != ids.size || word.isBlank() || slot !in 1..2) return null
        if (words.isEmpty() || ids.first() == placeholder) {
            if (needsLiteral || words.size > 1 || slot != 1) return null
            return arrayOf(word) to intArrayOf(ticket)
        }
        if (slot > words.size || protected(words.first(), ids.first())) return null
        if (words.size > slot && protected(words[slot], ids[slot])) return null
        val old = words.indexOf(word)
        if (old in 0 until slot || old > slot && protected(word, ids[old])) return null
        // Leave the engine-owned arrays untouched and replace only the duplicate's ticket.
        val count = words.size + if (old < 0) 1 else 0
        val end = if (old < 0) words.size else old
        val page = Array(count) { i ->
            when (i) {
                slot -> word
                in (slot + 1)..end -> words[i - 1]
                else -> words[i]
            }
        }
        val tickets = IntArray(count) { i ->
            when (i) {
                slot -> ticket
                in (slot + 1)..end -> ids[i - 1]
                else -> ids[i]
            }
        }
        return page to tickets
    }
}
