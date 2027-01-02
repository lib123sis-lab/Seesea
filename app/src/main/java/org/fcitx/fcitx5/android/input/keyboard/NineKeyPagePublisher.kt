// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.data.pinyin.MathSymbolSuggestions
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePool
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStore
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates

/** The focused reading, strip, segment actions and expanded rows belong to the same digit run. */
internal object NineKeyPagePublisher {
    /**
     * On an exact name, offer only readings that can consume the run. A short
     * name may share all digits with an ordinary word (很好 / 根号).
     */
    fun operatorPage(
        entry: MathSymbolSuggestions.Entry, words: List<String>, exact: Set<String>,
        preferName: Boolean, hidden: (String) -> Boolean,
    ): List<String> {
        val name = entry.name.takeUnless(hidden)
        val symbol = entry.symbol
        val first = words.firstOrNull()
        val symbolFirst = first != null && MathSymbolSuggestions.equivalent(first, symbol)
        val result = linkedSetOf<String>()
        if (!symbolFirst) {
            if (preferName && name != null) result.add(name)
            else words.firstOrNull { it in exact && !hidden(it) }?.let(result::add)
            if (result.isEmpty() && name != null) result.add(name)
        }
        result.add(symbol)
        if (name != null) result.add(name)
        fun append(word: String) {
            if (!MathSymbolSuggestions.equivalent(word, symbol) && !hidden(word)) result.add(word)
        }
        for (word in words) if (word in exact) append(word)
        // The ranking window can drop a whole reading before a symbol is
        // recognized. Retain those exact alternatives after the ranked choices.
        for (word in exact) if (word !in result) append(word)
        return result.toList()
    }

    /** An automatic split is useful for a real prefix, not for an unrelated
     * initials match on just the first digits or a word from the tail. */
    fun incompatibleFragments(
        digits: String, chips: List<NineKeySegmentedCandidates.Chip>, exact: Set<String>,
        reading: (String) -> String?,
    ): Set<String> {
        if (chips.isEmpty()) return emptySet()
        val rejected = HashSet<String>()
        for (chip in chips) {
            val word = chip.word
            if (word.length < 2 || word in exact) continue
            val code = reading(word)
            if (code == digits) continue
            if (chip.sectionIndex > 0 || (chip.remainingDigits.isNotEmpty() &&
                    (code.isNullOrEmpty() || !digits.startsWith(code)))) rejected.add(word)
        }
        return rejected
    }

    // A two-letter final syllable (ma, ni, le...) is also a pair of initials.
    // Never expand just that suffix into two unrelated words after a full sentence.
    fun conflictingTails(
        digits: String, preview: String?, ranked: List<String>, protected: Set<String>,
        exactReading: (String) -> String?,
    ): Set<String> {
        val first = ranked.firstOrNull() ?: return emptySet()
        if (first.length < 3 || preview == null || preview.length < 4) return emptySet()
        val reading = preview.trimEnd()
        val boundary = reading.length - 3
        if (boundary < 1 || reading[boundary] !in " '" || reading.count { it == ' ' || it == '\'' } != first.lastIndex ||
            org.fcitx.fcitx5.android.data.pinyin.PinyinDigits.encodeDigits(preview) != digits) return emptySet()
        var rejected: MutableSet<String>? = null
        for (word in ranked) {
            if (word.length != first.length + 1 || !word.regionMatches(0, first, 0, first.lastIndex) ||
                word in protected || word.takeLast(2).any { it !in '\u3400'..'\u9fff' }) continue
            // Valid alternatives (e.g. xi'an) must retain their own full spelling.
            if (exactReading(word) == digits) continue
            if (rejected == null) rejected = HashSet()
            rejected.add(word)
        }
        return rejected ?: emptySet()
    }

    fun pool(
        stamp: String, published: List<String>, broad: List<String>?, focused: Boolean, filtered: Boolean,
        sentences: List<String>, extra: List<String>, emoji: List<String>, formats: List<String>,
        literal: String?, chips: List<NineKeySegmentedCandidates.Chip>,
    ) = NineKeyCandidatePool(
        stamp, broad ?: published,
        sentences = when {
            focused -> emptyList()
            filtered -> sentences.filter { it in published }
            else -> sentences
        },
        otherWords = if (focused) emptyList() else extra,
        emoji = emoji, formatChips = formats, literalLabel = literal, segmentChips = chips.map { it.word },
    )

    fun publish(
        store: NineKeyCandidatePoolStore, pool: NineKeyCandidatePool, words: List<String>,
        shortcuts: List<PinyinCustomPhrase>, chips: List<NineKeySegmentedCandidates.Chip>,
        plan: NineKeySegmentedCandidates.Plan?, commit: (String) -> Unit,
    ) {
        store.store(pool)
        NineKeyLocalCandidates.setSegmentPlan(chips, plan?.sectionWords().orEmpty(),
            plan?.sections?.map { it.reading }.orEmpty())
        NineKeyLocalCandidates.updatePage(words, shortcuts, pool.otherWords, commit)
    }
}
