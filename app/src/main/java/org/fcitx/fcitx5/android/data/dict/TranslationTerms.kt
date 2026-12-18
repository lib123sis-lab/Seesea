// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import android.content.Context

/** Read on IO in the settings/IME process. Only matching terms cross the worker boundary. */
object TranslationTerms {
    private const val MAX_TERMS = 8
    const val MAX_LENGTH = 64

    /** Freeze personal terms for one request instead of reopening the dictionary per sentence. */
    internal fun forDocument(context: Context, text: String): (String) -> List<Pair<String, String>> {
        val store = UserDictStore(SharedPreferencesUserDictStorage(context))
        runCatching { DictionaryPacks.load(context) }
        val personal = store.translationEntries().filter { it.word in text }
        val packs = DictionaryPacks.current
        // Each imported pack has its own per-segment limit. Keep it local to each segment.
        val preferred = personal.filter { valid(it.word) && valid(it.translation) }.mapTo(hashSetOf()) { it.word }
        return { segment ->
            val imported = packs.flatMap { it.translations(segment) }.filterNot { it.word in preferred }
            match(personal + imported, segment)
        }
    }

    internal fun normalize(value: String) = value.trim().takeIf(::valid).orEmpty()

    private fun valid(value: String) = value.length in 1..MAX_LENGTH &&
        value.none { it.isISOControl() || it == '\u2028' || it == '\u2029' } &&
        "<|" !in value && "|>" !in value && "<｜" !in value && "｜>" !in value

    private fun Char?.latinWord() = this != null && (this in 'a'..'z' ||
        this in 'A'..'Z' || this in '0'..'9' || this == '_')

    internal fun match(entries: List<UserDictEntry>, text: String): List<Pair<String, String>> {
        val ordered = entries.asSequence()
            .filter { valid(it.word) && valid(it.translation) && it.word in text }
            .sortedWith(compareByDescending<UserDictEntry> { it.word.length }
                .thenByDescending { it.weight }.thenBy { it.word }.thenBy { it.code })
            .distinctBy { it.word }
        val taken = BooleanArray(text.length)
        val matches = mutableListOf<Pair<String, String>>()
        for ((word, _, _, translation) in ordered) {
            var from = text.indexOf(word)
            var found = false
            while (from >= 0) {
                val end = from + word.length
                if (!(word.first().latinWord() && text.getOrNull(from - 1).latinWord()) &&
                    !(word.last().latinWord() && text.getOrNull(end).latinWord()) &&
                    (from until end).none { taken[it] }
                ) {
                    taken.fill(true, from, end)
                    found = true
                }
                from = text.indexOf(word, from + 1)
            }
            if (found) matches += word to translation
            if (matches.size == MAX_TERMS) break
        }
        return matches
    }
}
