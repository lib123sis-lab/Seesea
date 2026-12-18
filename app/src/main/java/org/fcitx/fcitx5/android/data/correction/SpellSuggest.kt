// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.data.correction.CorrectionConfidence
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin
import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.fcitx.fcitx5.android.data.lm.ConfusionSets

/**
 * 二.4 lightweight spelling check.
 *
 * The engine only ever proposes **single-character** replacements for the last committed
 * window. It never rewrites a whole sentence and never edits text by itself; the caller may
 * mark [Suggestion.index] with a composing region and offer the chips in the candidate bar.
 */
internal object SpellSuggest {
    const val WINDOW = 20
    const val MAX_SUGGESTIONS = 3
    const val PREFS_NAME = "input-tools"
    const val PREF_ENABLED = "spell_suggest_enabled"
    const val PREF_AUTOCORRECT = "spell_autocorrect"
    const val DEFAULT_ENABLED = true
    /** Automatic mode is the shipped default, so confident single-character fixes apply too. */
    const val DEFAULT_AUTOCORRECT = false

    data class Suggestion(
        val index: Int,
        val wrong: String,
        val suggestions: List<String>,
        /** G6：这组替换的读音关系，决定随 chip 下发的置信度（见 [CorrectionConfidence]）。 */
        val match: CorrectionConfidence.Match = CorrectionConfidence.Match.NEAR_SOUND,
    )

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(PREF_ENABLED, DEFAULT_ENABLED)

    fun autocorrect(context: Context): Boolean =
        prefs(context).getBoolean(PREF_AUTOCORRECT, DEFAULT_AUTOCORRECT)

    fun setEnabled(context: Context, value: Boolean) =
        prefs(context).edit().putBoolean(PREF_ENABLED, value).apply()

    fun setAutocorrect(context: Context, value: Boolean) =
        prefs(context).edit().putBoolean(PREF_AUTOCORRECT, value).apply()

    /** Default placeholder lexicon: at most 500 syllable→character entries from the shipped table. */
    fun defaultLexicon(): Map<String, List<String>> = HandwritingPinyin.readingMap().entries
        .take(500)
        .map { (ch, reading) -> reading to ch.toString() }
        .groupBy({ it.first }, { it.second })

    /**
     * Last-[WINDOW]-character spelling check. Latin runs use duplicated-vowel/syllable slips;
     * Chinese text uses the confusion sets when available. Returns an empty list when disabled
     * or when no single-character replacement is defensible.
     */
    fun suggest(
        text: String,
        enabled: Boolean = true,
        lexicon: Map<String, List<String>> = defaultLexicon(),
        confusions: ConfusionSets? = null,
        scorer: BigramScorer? = null,
    ): List<Suggestion> {
        if (!enabled || text.isBlank()) return emptyList()
        val windowStart = (text.length - WINDOW).coerceAtLeast(0)
        val tail = text.substring(windowStart)
        val latinStart = tail.indexOfLast { !(it in 'a'..'z' || it in 'A'..'Z') } + 1
        val latin = tail.substring(latinStart)
        if (latin.length >= 2) {
            return latinSuggestions(text, latin, lexicon, scorer)
        }
        val last = text.last()
        if (last.code in 0x3400..0x9fff || last.code in 0x20000..0x323af) {
            val alternatives = confusions?.samePinyin(last)
                ?.map { it.toString() }
                ?.filter { it != last.toString() }
                ?.distinct()
                ?.take(MAX_SUGGESTIONS)
                .orEmpty()
            if (alternatives.isNotEmpty()) {
                // 同音节、不同调：拼音方案不带声调，只能确定读音，因此是 LOST_TONE（置信度 0.8）。
                return listOf(
                    Suggestion(
                        text.lastIndex,
                        last.toString(),
                        alternatives,
                        CorrectionConfidence.Match.LOST_TONE
                    )
                )
            }
        }
        return emptyList()
    }

    /** Marks only the wrong character; the committed text is untouched. */
    fun markComposingRegion(connection: InputConnection, suggestion: Suggestion): Boolean =
        runCatching {
            connection.setComposingRegion(suggestion.index, suggestion.index + suggestion.wrong.length)
            true
        }.getOrDefault(false)

    /** Optional red Spannable for the wrong character, for callers that can render it. */
    fun highlight(text: String, suggestion: Suggestion, color: Int): SpannableString {
        val out = SpannableString(text)
        val start = suggestion.index.coerceIn(0, text.length)
        val end = (start + suggestion.wrong.length).coerceAtMost(text.length)
        if (start < end) out.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return out
    }

    private fun latinSuggestions(
        text: String,
        latin: String,
        lexicon: Map<String, List<String>>,
        scorer: BigramScorer?,
    ): List<Suggestion> {
        val lower = latin.lowercase()
        // G6：变体连同它的读音关系一起记，最终随 chip 下发置信度。
        val variants = LinkedHashMap<String, CorrectionConfidence.Match>()
        // nihaoo -> nihao (drop one of a duplicated trailing vowel)：读音没变，只是多写了一个字母。
        if (lower.length >= 3 && lower[lower.lastIndex] == lower[lower.lastIndex - 1]) {
            variants[lower.dropLast(1)] = CorrectionConfidence.Match.SAME_TONE
        }
        // common initial/final confusions, single-character edits only：声母/韵母近似。
        fun fuzzy(variant: String) {
            if (variant != lower) {
                variants.putIfAbsent(variant, CorrectionConfidence.Match.NEAR_SOUND)
            }
        }
        fuzzy(lower.replace("zh", "z"))
        fuzzy(lower.replace("ch", "c"))
        fuzzy(lower.replace("sh", "s"))
        fuzzy(lower.replace("ing", "in"))
        fuzzy(lower.replace("eng", "en"))
        for ((variant, match) in variants) {
            if (variant == lower) continue
            val suffix = lexicon.keys
                .filter { variant.endsWith(it) }
                .maxByOrNull { it.length }
                ?: continue
            val chars = lexicon[suffix]
                ?.distinct()
                ?.take(MAX_SUGGESTIONS)
                .orEmpty()
            if (chars.isEmpty()) continue
            val start = text.length - latin.length
            // The suggestion only replaces the last syllable, so the slip must sit inside that
            // syllable. `woxiangchifan` -> `woxiangcifan` also ends in `fan`, but the edit is ten
            // characters earlier: rewriting the tail there would mangle a valid sentence.
            val suffixStart = variant.length - suffix.length
            val wrongIndex = findChangedIndex(text, start, lower, variant) ?: continue
            if (wrongIndex - start < suffixStart) continue
            val wrongOffset = (wrongIndex - start).coerceIn(0, latin.lastIndex)
            return listOf(
                Suggestion(wrongIndex, latin[wrongOffset].toString(), rank(chars, text, scorer), match)
            )
        }
        return emptyList()
    }

    private fun findChangedIndex(text: String, start: Int, original: String, variant: String): Int? {
        val limit = minOf(original.length, variant.length)
        for (offset in 0 until limit) {
            if (original[offset] != variant[offset]) return start + offset
        }
        return if (original.length > variant.length) start + variant.length else null
    }

    private fun rank(chars: List<String>, text: String, scorer: BigramScorer?): List<String> {
        if (scorer == null) return chars
        val previous = text.dropLast(1).lastOrNull()?.toString() ?: ""
        return chars.sortedByDescending { candidate ->
            val prevId = if (previous.isEmpty()) -1 else scorer.id(previous)
            val id = scorer.id(candidate)
            if (prevId < 0 || id < 0) 0f else scorer.normalizedBigram(prevId, id)
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
