/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars

/** A T9 key narrows the search. Only the typed letters can confirm a 26-key match. */
internal object PinyinSupplement {
    const val MAX_WORDS = 6

    fun shouldQuery(preedit: String, engineCandidates: Int): Boolean =
        engineCandidates <= 2 && preedit.length in 2..NineKeyCandidateRules.MAX_DIGITS &&
            preedit.all { it in 'a'..'z' }

    fun words(preedit: String, max: Int = MAX_WORDS): List<String> {
        val snapshot = NineKeyLexicon.current() ?: return emptyList()
        return collect(preedit, max, snapshot.full, snapshot.index, snapshot.all) {
            snapshot.full.readyPinyinOf(it) ?: SingleSyllableChars.primarySyllables(it)
        }
    }

    internal fun collect(
        code: String, max: Int, full: NineKeyFull, initials: NineKeyTable, all: NineKeyAll,
        readingOf: (String) -> String?,
    ): List<String> {
        if (max <= 0 || !shouldQuery(code, 0)) return emptyList()
        val digits = NineKeyCandidateRules.encodeDigits(code)
        val out = LinkedHashSet(full.spelledWords(code, max))
        if (out.size >= max) return out.toList()

        // Inspect a bounded pool before applying the visible limit. Keep the reading
        // attached to each prefix hit, since a reverse index can lose polyphone variants.
        val budget = max * 4
        val words = ArrayList<String>(budget)
        val readings = ArrayList<String>(budget)
        full.appendPrefix(digits, words, readings, budget)
        for (i in words.indices) {
            if (readings[i].replace("'", "").startsWith(code)) out.add(words[i])
            if (out.size >= max) return out.toList()
        }
        words.clear()
        initials.appendWords(digits, words, budget)
        for (word in words) {
            val reading = readingOf(word) ?: continue
            val parts = reading.split('\'')
            if (parts.size == code.length && parts.indices.all { parts[it].firstOrNull() == code[it] })
                out.add(word)
            if (out.size >= max) return out.toList()
        }
        words.clear()
        all.appendPrefix(digits, words, budget)
        for (word in words) {
            if (readingOf(word)?.replace("'", "")?.startsWith(code) == true) out.add(word)
            if (out.size >= max) break
        }
        return out.toList()
    }
}
