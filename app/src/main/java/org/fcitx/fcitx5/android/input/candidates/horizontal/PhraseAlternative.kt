// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull

/** One alternate, never an automatic replacement. Look only at the primary
 * segmentation already computed for this frame and bounded exact buckets.
 * A digit match alone does not establish a pronunciation. */
internal object PhraseAlternative {
    fun lookup(path: List<String>, anchor: String, full: NineKeyFull): String? {
        val pos = JiebaPos.current
        val known = CommonReadings.current
        fun bucket(key: String): List<String> {
            val words = full.spelledWords(key.replace("'", ""), 9, key)
            return if (words.size > 8) emptyList() else words
        }
        fun unique(key: String): String? {
            val letters = key.replace("'", "")
            val word = known.exactWords(letters).singleOrNull() ?: return null
            if (known.supplementalScore(word) == 1 && full.spelledWords(letters, 2).any { it != word })
                return null
            return word.takeIf { known.readingOf(it, letters) == key.replace('\'', ' ') }
        }
        return find(path, anchor, ::bucket, ::unique, pos::posOf, pos::frequency)
    }

    internal fun find(
        path: List<String>, anchor: String, bucket: (String) -> List<String>,
        unique: (String) -> String?, tag: (String) -> String?, frequency: (String) -> Int,
    ): String? {
        if (path.size !in 4..6 || path.any { it.length < 2 }) return null
        fun key(from: Int, to: Int) = path.subList(from, to).joinToString("'")
        val first = key(0, 2)
        val last = key(path.size - 2, path.size)
        if (path.size == 4) {
            val left = unique(first)
            val right = unique(last)
            if (left != null && anchor.length == 4 && left != anchor.take(2) &&
                anchor.take(2) in bucket(first)) return null
            if (left != null && right != null) {
                if (anchor.length == 4 && right != anchor.takeLast(2) &&
                    anchor.takeLast(2) in bucket(last)) return null
                return left + right
            }
            if (left != null && left in bucket(first)) {
                val options = bucket(last)
                val suffix = options.singleOrNull()
                if (suffix?.length == 2 && (tag(suffix) in contentTags ||
                    (tag(left) == "n" && tag(suffix) == "p" && frequency(suffix) >= 100))) return left + suffix
                if (tag(left) == "n" && options.size > 1) {
                    val verb = options.singleOrNull { tag(it) == "v" } ?: return null
                    val competing = options.filter { it != verb }.maxOf(frequency)
                    if (frequency(verb) >= maxOf(100, 3 * competing)) return left + verb
                }
            }
        }
        if (anchor.length != path.size || anchor.any { it !in '㐀'..'鿿' }) return null
        val left = anchor.take(2)
        val right = anchor.takeLast(2)
        // A subject before an action. Require support for the entire unchanged
        // predicate and a distinct, more frequent reading of the same noun slot.
        if (tag(left) == "n" && tag(anchor.substring(2, 3)) == "v" &&
            anchor.drop(2) in bucket(key(2, path.size))) {
            val nouns = bucket(first).filter { it.length == 2 && tag(it) == "n" }
            if (left !in nouns) return null
            val best = nouns.maxOfOrNull(frequency) ?: return null
            if (best <= frequency(left)) return null
            return nouns.singleOrNull { frequency(it) == best }?.plus(anchor.drop(2))
        }
        // After a modal, keep a verb-object reading alongside a homophone noun.
        if (path.size != 5 && tag(right) == "n" &&
            tag(anchor.substring(path.size - 4, path.size - 2)) in modalTags &&
            left in bucket(first) && (path.size == 4 || anchor.substring(2, 4) in bucket(key(2, 4)))) {
            val words = bucket(last)
            if (right !in words) return null
            val verb = words.singleOrNull {
                it.length == 2 && tag(it.take(1)) == "v" && tag(it.takeLast(1)) == "n"
            } ?: return null
            return anchor.dropLast(2) + verb
        }
        return null
    }

    private val contentTags = setOf("n", "v", "vn")
    private val modalTags = setOf("c", "v")
}
