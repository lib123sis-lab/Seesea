// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.data.pinyin.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.PinyinSpill

/** One render's text and selection indices. A displayed word must always move with its own
 * engine index or action ID. Never mutate arrays borrowed from the engine or the adapter. */
internal class StripEntries(words: Array<String>, ids: IntArray) {
    var words = words
        private set
    var ids = ids
        private set

    fun replace(pair: Pair<Array<String>, IntArray>) = replace(pair.first, pair.second)

    fun replace(values: Array<String>, tickets: IntArray) {
        words = values
        ids = tickets
    }

    fun removeHidden() {
        if (words.none(HiddenCandidates::isHidden)) return
        val visible = HiddenCandidates.visible(words, ids)
        replace(visible.texts, visible.nativeIndices)
    }

    fun removeSpills(code: String) {
        if (code.length < 2 || words.none { PinyinSpill.matches(it, code) }) return
        val keep = words.indices.filterNot { PinyinSpill.matches(words[it], code) }
        select(keep)
    }

    fun detach() = replace(words.copyOf(), ids.copyOf())

    /** Engine labels are already converted. Only compare local Han words of matching
     * length, keeping the first raw word and its ticket. Bound conversion to one native page. */
    fun dedupeMixedScript(display: (Int, String) -> String) {
        if (ids.none { it >= 0 } || ids.none { it < 0 }) return
        val native = HashSet<String>()
        val lengths = HashSet<Int>()
        for (i in words.indices) if (ids[i] >= 0) {
            native.add(words[i])
            lengths.add(words[i].length)
        }
        val seen = HashSet<String>()
        var remaining = 16
        var keep: IntArray? = null
        var count = 0
        for (i in words.indices) {
            val word = words[i]
            val label = if (ids[i] < 0 && remaining > 0 && word.length in lengths &&
                word !in native && word.any { it in '㐀'..'鿿' }) {
                remaining--
                display(ids[i], word)
            } else word
            if (label in native && !seen.add(label)) {
                if (keep == null) keep = IntArray(words.size) { it }
            } else {
                if (keep != null) keep[count] = i
                count++
            }
        }
        keep?.let { positions -> remap(count) { positions[it] } }
    }

    fun removeAt(at: Int) = remap(words.size - 1) { if (it < at) it else it + 1 }

    private inline fun remap(size: Int, index: (Int) -> Int) {
        val source = words
        val tickets = ids
        words = Array(size) { source[index(it)] }
        ids = IntArray(size) { tickets[index(it)] }
    }

    /** A shortened order is a filter, except when ranking just the first window. */
    fun reorder(order: IntArray?) {
        if (order != null) remap(order.size) { order[it] }
    }

    fun reorderPrefix(order: IntArray?) {
        if (order != null) remap(words.size) { order.getOrNull(it) ?: it }
    }

    fun select(positions: List<Int>) = remap(positions.size) { positions[it] }

    fun demoteFirst(to: Int) {
        if (to in 1..words.lastIndex) remap(words.size) {
            when {
                it < to -> it + 1
                it == to -> 0
                else -> it
            }
        }
    }

    fun promote(from: Int, to: Int) = replace(StripPromotion.move(words, ids, from, to))

    /** Keep the leading word. A native punctuation ticket can consume only part of the code. */
    fun offerMathSymbol(symbol: String, name: String? = null) {
        val first = words.firstOrNull()?.let { MathSymbolSuggestions.equivalent(it, symbol) } == true
        fun replaced(i: Int) = ids[i] == NineKeyLocalCandidates.PLACEHOLDER_INDEX ||
            words[i] == name || MathSymbolSuggestions.equivalent(words[i], symbol)
        if (words.indices.any(::replaced)) select(words.indices.filterNot(::replaced))
        if (name != null) insert(0, name, MATH_NAME_INDEX)
        insert(if (first || words.isEmpty()) 0 else 1, symbol, MATH_SYMBOL_INDEX)
    }

    /** Restore from the current engine revision only. The second selection owns the first slot. */
    fun restoreSelections(
        first: String?, visible: String?, engineWords: Array<String>, engineIds: IntArray,
        hidden: (String) -> Boolean
    ) {
        for (slot in 0..1) {
            val word = (if (slot == 0) first else visible) ?: continue
            if (hidden(word)) continue
            val at = words.indexOf(word)
            if (at in 0..slot) continue
            if (at >= 0) {
                promote(at, slot)
                continue
            }
            val source = engineWords.indexOf(word)
            if (source !in engineIds.indices) continue
            insert(minOf(slot, words.size), word, engineIds[source])
        }
    }

    fun insert(at: Int, word: String, id: Int) {
        val values = words + word
        val tickets = ids + id
        if (at < words.size) {
            words.copyInto(values, at + 1, at)
            ids.copyInto(tickets, at + 1, at)
            values[at] = word
            tickets[at] = id
        }
        replace(values, tickets)
    }
}
