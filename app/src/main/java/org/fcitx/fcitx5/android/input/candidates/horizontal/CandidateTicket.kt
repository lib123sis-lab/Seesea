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


/** Auxiliary selection IDs are negative and disjoint from native engine indices. */
internal const val EMOJI_AUX_INDEX = -99_999
internal const val CONTRACTION_BASE = -100_900
// The strip and expanded grid must both dispatch all four pronoun slots through the English editor.
internal fun isContractionIndex(index: Int): Boolean = index in (CONTRACTION_BASE - 3)..CONTRACTION_BASE
internal const val PHRASE_INDEX_BASE = -101_000
internal const val HOTWORD_INDEX_BASE = -102_000
internal const val SENTENCE_INDEX_BASE = -105_000
internal const val GENERATED_SENTENCE_INDEX_BASE = -105_100

/** How many whole-run sentence chips one frame may add (64 table words would flood it). */
internal const val MAX_SENTENCE_CHIPS = 8
internal val generatedIndices = (GENERATED_SENTENCE_INDEX_BASE - MAX_SENTENCE_CHIPS + 1)..GENERATED_SENTENCE_INDEX_BASE
internal const val NATIVE_ALTERNATIVE_INDEX_BASE = -105_200
internal val nativeAlternativeIndices =
    (NATIVE_ALTERNATIVE_INDEX_BASE - MAX_SENTENCE_CHIPS + 1)..NATIVE_ALTERNATIVE_INDEX_BASE
internal const val VERIFIED_SENTENCE_PREFIX_INDEX = -105_300
internal const val SYLLABLE_INDEX_BASE = -106_000
internal const val INITIAL_INDEX_BASE = SYLLABLE_INDEX_BASE - 900

/** `@` 已上屏时的邮箱后缀行；使用 aux 区（负索引），点击走 commitAuxiliary。 */
internal const val EMAIL_INDEX_BASE = -107_000

/** 学习记忆整词（chenlong → 陈隆）的专用 aux 索引段，仅用于 26 键候选条提位。 */
internal const val LEARNED_INDEX_BASE = -104_000
internal const val LEARNED_CANDIDATE_LIMIT = 8
internal val learnedIndices = (LEARNED_INDEX_BASE - LEARNED_CANDIDATE_LIMIT + 1)..LEARNED_INDEX_BASE

/** 学习式模糊音召回的 aux 索引基址。 */
internal const val FUZZY_INDEX_BASE = -109_000
// Separate from the Latin ticket range (-110000..-110099) and emoticon actions.
internal const val PERSONAL_INDEX_BASE = -120_000
internal const val COMMON_INDEX_BASE = -115_000
internal const val ADAPTIVE_INDEX_BASE = -115_200
internal const val QUESTION_INDEX_BASE = -115_100
// The expanded grid must preserve the whole-reading action even for a single ASCII glyph.
internal const val MATH_SYMBOL_INDEX = -115_300
internal const val MATH_NAME_INDEX = -115_301
internal const val PHRASE_ALTERNATIVE_INDEX = -115_302
internal fun isCommonIndex(index: Int) = index == PHRASE_ALTERNATIVE_INDEX ||
    index == MATH_SYMBOL_INDEX || index == MATH_NAME_INDEX ||
    index in (COMMON_INDEX_BASE - 51)..COMMON_INDEX_BASE ||
    index in (QUESTION_INDEX_BASE - 1)..QUESTION_INDEX_BASE ||
    index in (ADAPTIVE_INDEX_BASE - 2)..ADAPTIVE_INDEX_BASE

// Exact and composed whole-code readings outside the visible strip keep their
// own commit paths. Prefix edits and engine offsets belong to another window.
internal fun isExpandedReading(index: Int) = isCommonIndex(index) ||
    index in (SENTENCE_INDEX_BASE - MAX_SENTENCE_CHIPS + 1)..SENTENCE_INDEX_BASE ||
    index in generatedIndices || index in nativeAlternativeIndices || index in learnedIndices
