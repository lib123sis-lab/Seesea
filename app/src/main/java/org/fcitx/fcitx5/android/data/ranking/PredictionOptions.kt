/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

/** Saved switches apply to both layouts. Before opt-in, keep nine-key quiet. */
internal data class PredictionOptions(val nine: Boolean, val next: Boolean, val typed: Boolean) {
    val enabled get() = next || typed

    fun words(previous: String, predicted: List<String>, pos: JiebaPos? = null, emoji: Boolean = true): List<String> {
        if (restoreToolbar(previous)) return emptyList()
        val bigrams = if (next) predicted.filter { word -> word.any(Char::isLetterOrDigit) }.distinct() else emptyList()
        if (!typed) return bigrams.take(3)
        // Date rows are full phrases ("明天上午"). Only append the uncommitted suffix.
        val suggestions = AssociativeSuggestion.suggest(previous, pos ?: JiebaPos.EMPTY)
        val dates = suggestions.mapNotNull {
            if (it.type == AssociativeSuggestion.Type.DATE && it.text.startsWith(previous))
                it.text.removePrefix(previous).takeIf(String::isNotEmpty)
            else null
        }
        if (dates.isNotEmpty()) return (dates + bigrams).distinct().take(3)
        val followUps = suggestions.mapNotNull {
            when (it.type) {
                AssociativeSuggestion.Type.EMOJI -> it.text.takeIf { emoji }
                else -> null
            }
        }
        return (bigrams.take(2) + followUps).distinct().take(3)
    }

    companion object {
        // Repeated interjections end the turn. Do not wake the predictor after commit.
        private const val INTERJECTIONS = "哈呵嘿嘻啊嗯哦哇"

        // A partial choice can leave a single final syllable for the next commit.
        fun finishesRepeat(word: String, suffix: () -> CharSequence?): Boolean {
            if (word.length != 1 || word[0] !in INTERJECTIONS) return false
            val tail = suffix() ?: return false
            return tail.length == 2 && tail[0] == word[0] && tail[1] == word[0]
        }

        fun restoreToolbar(text: String) = text.length >= 2 && text.first() in INTERJECTIONS &&
            text.all { it == text.first() }

        fun resolve(nine: Boolean, next: Boolean?, typed: Boolean?) =
            PredictionOptions(nine, next ?: !nine, typed ?: !nine)
    }
}
