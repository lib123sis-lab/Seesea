// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** A native index belongs to one candidate revision and one editor. Never relocate by text. */
internal class CandidateTicket(
    val index: Int,
    val text: String,
    val revision: Long,
    val owner: Long,
    val movement: Long,
    val connection: Any
) {
    fun current(revision: Long, owner: Long, movement: Long, connection: Any?, visible: Boolean) =
        visible && this.revision == revision && this.owner == owner &&
            this.movement == movement && this.connection === connection

    companion object {
        /** Retain the first engine occurrence when promoting a learned word. */
        fun learnedSelectionIndex(word: String, texts: Array<String>, indices: IntArray, local: Int): Int {
            val position = texts.indices.firstOrNull { texts[it] == word && it < indices.size && indices[it] >= 0 }
            return if (position != null) indices[position] else local
        }
    }
}
