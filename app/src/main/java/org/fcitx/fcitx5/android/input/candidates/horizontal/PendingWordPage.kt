// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.utils.EditorIdentity
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CorrectionSearch

// Only a unique full spelling with a single interior gap can precede the native page.
// Keep fuzzy substitutions, initials, place-name alternatives and unfinished tails in rank order.
internal fun previewOmission(code: String, hits: List<AdaptiveCorrection.Hit>): String? {
    val hit = hits.singleOrNull() ?: return null
    if (!hit.strong || hit.abbreviated || hit.contextBackup || hit.missingCityOnset ||
        hit.edits != 2 || hit.substitutions.isNotEmpty() || hit.word.length < 4 ||
        code.length !in 8..40 || hit.target.startsWith(code) ||
        CorrectionSearch.missingPair(code, hit.target) !in 1 until code.length) return null
    return hit.word
}

internal const val PENDING_WORD_INDEX = Int.MIN_VALUE + 65
internal fun isPendingWordIndex(index: Int) = index in PENDING_WORD_INDEX..(PENDING_WORD_INDEX + 2)

/** Decide before the space key clears the local spelling. A native space
 * queued behind the letters uses the finished page, never a prefix index. */
internal enum class PinyinSpace {
    PENDING_WORD, ENGINE, STRIP;

    companion object {
        fun target(page: PendingWordPage?, epoch: Long, code: String, previewAhead: Boolean) = when {
            page != null && page.current(epoch) && page.code == code -> PENDING_WORD
            previewAhead || page != null -> ENGINE
            else -> STRIP
        }
    }
}

/** A pending page is bound to typed letters, never to the previous native indices. */
internal class PendingWordPage(val code: String, val words: List<String>, private val key: Long = 0L) {
    fun current(epoch: Long) = key == epoch

    init {
        require(code.isNotEmpty() && words.size in 1..3)
    }

    val indices = IntArray(words.size) { PENDING_WORD_INDEX + it }

    fun accepts(
        index: Int, word: String, currentCode: String, eligible: List<String>,
        displayed: Array<String>, tickets: IntArray,
    ): Boolean = isPendingWordIndex(index) && words.getOrNull(index - PENDING_WORD_INDEX) == word &&
        code == currentCode && words == eligible && displayed.asList() == words && indices.contentEquals(tickets)
}

/** No speculative engine index. Only a user tap on this exact pending spelling may be replayed. */
internal class WaitingPrefix(val code: String, val word: String, private val epoch: Long, private val owner: EditorIdentity) {
    var tapped = false
    fun nativeIndex(key: Long, session: Long, edit: Long, connection: Any?, words: Array<String>, ids: IntArray): Int? {
        if (!tapped || key != epoch || !owner.matches(session, edit, connection)) return null
        return ids.getOrNull(words.indexOf(word))?.takeIf { it >= 0 }
    }

    companion object {
        /** A guessed last syllable must not dislodge an attested, selectable stem.
         * Never create a ticket: the native prefix must leave the onset in composition. */
        inline fun preferred(code: String, words: Array<String>, ids: IntArray,
            confirmed: (String, String) -> Boolean, knownWhole: (String) -> Boolean,
            nativeWords: Array<String> = words, nativeIds: IntArray = ids): Int {
            val head = words.firstOrNull() ?: return -1
            if (ids.size != words.size || nativeWords.size != nativeIds.size) return -1
            val spelling = stem(code) ?: return -1
            if (head == code) {
                return words.indices.firstOrNull { i ->
                    val word = words[i]
                    i > 0 && word.length in 2..8 && word.all { it in '㐀'..'鿿' } &&
                        (nativeIds.getOrNull(nativeWords.indexOf(word)) ?: -1) >= 0 && confirmed(spelling, word)
                } ?: -1
            }
            if (head.length !in 3..9 ||
                !head.all { it in '㐀'..'鿿' }) return -1
            val shorter = head.dropLast(1)
            val position = words.indexOf(shorter)
            if (position <= 0 || !confirmed(spelling, shorter) || knownWhole(head)) return -1
            val source = nativeWords.indexOf(shorter)
            if (source < 0 || nativeIds[source] < 0) return -1
            if (ids[0] < 0 && (nativeIds.getOrNull(nativeWords.indexOf(head)) ?: -1) < 0) return -1
            return position
        }

        fun stem(code: String): String? = if (code.length in 5..16 && code.last() in "bpmfdtlkhjqxzcswy" &&
            code.all { it in 'a'..'z' }) code.dropLast(1) else null
    }
}
