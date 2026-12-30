// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions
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
        for (word in words) if (word in exact && !hidden(word)) result.add(word)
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
