// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.expanded

/** Native tickets always consume the head. A later syllable must retain the
 * preceding phrase, even when its character also occurs in the first syllable. */
internal object FocusedOptions {
    const val FIRST_ID = -116_000
    const val MAX_EDITS = 120
    fun isEdit(id: Int) = id in (FIRST_ID - MAX_EDITS + 1)..FIRST_ID
    data class Edit(val label: String, val phrase: String)

    // The user chooses a single character. The other positions must stay exactly
    // as displayed, even when the native engine has no prefix ticket for them.
    fun edits(phrases: List<String>, focus: Int, count: Int, alternatives: List<String>,
              exact: Collection<String> = emptyList(), limit: Int = 2,
              hidden: (String) -> Boolean): List<Edit> {
        if (focus !in 1 until count) return emptyList()
        val source = phrases.filter { it.length == count && it.all { c -> c in '㐀'..'鿿' } && !hidden(it) }
        val anchor = source.firstOrNull() ?: return emptyList()
        // Prioritise a genuine one-position alternative over an unrelated phrase.
        val labels = source.sortedBy { word ->
            word.indices.count { it != focus && word[it] != anchor[it] }
        }.map { it[focus].toString() } + alternatives
        return (labels.asSequence() + exact.asSequence()).distinct()
            .filter { exact.isEmpty() || it in exact }
            .filter { it.length == 1 && it[0] in '㐀'..'鿿' && !hidden(it) }
            .map { Edit(it, anchor.replaceRange(focus, focus + 1, it)) }
            .filterNot { hidden(it.phrase) }.take(limit.coerceIn(0, MAX_EDITS)).toList()
    }

    fun select(pool: List<String>, prefixes: List<String>, skip: (String) -> Boolean): List<Int> {
        val anchor = prefixes.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val prior = anchor.dropLast(1)
        val eligible = prefixes.filter { it.length == anchor.length && it.startsWith(prior) }.distinct()
        val slots = LinkedHashMap<String, Int>()
        for ((id, word) in pool.withIndex()) {
            if (word.length < anchor.length || !word.startsWith(prior) || skip(word)) continue
            val key = word.take(anchor.length)
            if (key !in eligible) continue
            if (key !in slots || word == key && pool[slots.getValue(key)] != key) slots[key] = id
        }
        return eligible.mapNotNull { slots[it] }.take(2)
    }
}
