/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.candidates.horizontal.isExpandedReading
import org.fcitx.fcitx5.android.input.candidates.horizontal.isContractionIndex

import org.fcitx.fcitx5.android.input.candidates.LatinCandidates

/**
 * Composition rules that keep the expanded dropdown different from the strip it mirrors.
 *
 * The strip already shows the first `stripVisibleCount` chips of the ranked list (the 😊 entry
 * included), but the dropdown used to render that same snapshot from index 0 and therefore showed
 * "县 项 想 😊" twice. The dropdown must continue *after* the strip, not repeat it:
 *
 * 1. start at the number of chips the strip rendered ([startOffset]),
 * 2. never repeat a text that is still on the strip ([dropShownPairs]),
 * 3. drop pure-latin chips while a Chinese composition is producing Chinese candidates
 *    ([dropLatinWhenChinesePairs]) — the English t9 / spell suggestions otherwise leak into the
 *    Chinese grid as `hangzhou` / `hang` / `han`,
 * 4. emoji ordering lives in [CandidateGrid.buildGrid], so the 😊 entry always lands on the last
 *    row instead of between two words.
 */
internal object ExpandedDedup {

    /**
     * First index the dropdown may render: the strip already owns everything before it. Clamped to
     * [total] so a stale/oversized strip count can never point past the candidate list.
     */
    fun startOffset(stripVisibleCount: Int, total: Int): Int {
        val safeTotal = total.coerceAtLeast(0)
        return stripVisibleCount.coerceIn(0, safeTotal)
    }

    /**
     * D4-D: how many leading chips the strip is really showing.
     *
     * [stripVisibleCount] is 0 while the strip is between layouts or already detached, in which
     * case the snapshot length is the best evidence of what the user saw; a stale larger count is
     * clamped to the snapshot so the dropdown never starts past the visible chips.
     */
    fun shownCount(stripVisibleCount: Int, snapshotSize: Int): Int {
        val snapshot = snapshotSize.coerceAtLeast(0)
        return stripVisibleCount.takeIf { it > 0 }?.coerceAtMost(snapshot) ?: snapshot
    }

    /** [items] without the texts the strip currently shows, keeping the pair (text, index). */
    fun dropShownPairs(
        items: List<Pair<String, Int>>,
        shown: Collection<String>,
    ): List<Pair<String, Int>> {
        if (shown.isEmpty() || items.isEmpty()) return items
        val shownSet = shown as? Set<String> ?: shown.toHashSet()
        return items.filterNot { it.first in shownSet }
    }

    private val clockText = Regex("""(?:[0-9]{1,2}[:时点][0-9]{1,2}分?|[一二三四五六七八九十零〇两]{1,3}[时点][一二三四五六七八九十零〇两]{1,3}分)""")

    /** A compact nine-key row may fit every word and its picker. Only the existing action
     * can change surfaces, and only if the complete grid, including deep matches, is empty. */
    fun emptyGridPicker(
        items: List<Pair<String, Int>>, shown: Set<String>, digits: String?,
        remaining: List<Pair<String, Int>>,
    ): Pair<String, Int>? {
        if (digits.isNullOrEmpty() || remaining.isNotEmpty() ||
            items.size < 3 || shown.size != items.size) return null
        val tail = items.last()
        return tail.takeIf { CandidateEmoji.isEntry(it.second) && items.all { item -> item.first in shown } }
    }

    /** Move duplicate kinds of shortcuts behind text, never rewrite a selection index. */
    fun <T> balance(items: List<T>, label: (T) -> String): List<T> {
        var symbols = false
        var clock = false
        val main = ArrayList<T>(items.size)
        val extra = ArrayList<T>()
        for (entry in items) {
            val text = label(entry)
            val defer = when {
                text.isNotEmpty() && (text.codePointAt(0) in 0x1F000..0x1FAFF ||
                    text.first().code in 0x2300..0x27BF) -> symbols.also { symbols = true }
                text.length in 3..9 && clockText.matches(text) -> clock.also { clock = true }
                else -> false
            }
            if (defer) extra.add(entry) else main.add(entry)
        }
        if (extra.isEmpty()) return items
        main.addAll(extra)
        return main
    }

    /** Latin letters only (`hangzhou`, `hang`, `han`); punctuation/emoji/CJK return false. */
    fun isPureLatin(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasLetter = false
        for (ch in text) {
            val letter = ch in 'a'..'z' || ch in 'A'..'Z'
            if (!letter) return false
            hasLetter = true
        }
        return hasLetter
    }

    /** True when [text] holds at least one Han/Hiragana/Katakana/Hangul character. */
    fun hasCjk(text: String): Boolean = text.any { ch ->
        val code = ch.code
        code in 0x3400..0x4DBF ||
            code in 0x4E00..0x9FFF ||
            code in 0xF900..0xFAFF ||
            code in 0x3040..0x30FF ||
            code in 0xAC00..0xD7A3
    }

    /**
     * C: numeric literal such as `9,898` / `9898` / `3.14`.
     *
     * A Chinese composition must not surface digit chips in the grid; the engine offers them as
     * literal fallbacks and they take a cell away from real words. Digits plus thousands/decimal
     * separators only — anything containing a letter or a CJK character is not numeric.
     */
    fun isNumericLike(text: String): Boolean {
        var hasDigit = false
        for (ch in text) {
            when {
                ch in '0'..'9' -> hasDigit = true
                ch == ',' || ch == '.' || ch == '，' || ch == '．' || ch.isWhitespace() -> Unit
                else -> return false
            }
        }
        return hasDigit
    }

    /** C: [items] without numeric literals (Chinese composition grid). */
    fun dropNumericPairs(items: List<Pair<String, Int>>): List<Pair<String, Int>> =
        if (items.isEmpty()) items else items.filterNot { isNumericLike(it.first) }

    /** String-only variant of [dropNumericPairs]. */
    fun dropNumeric(items: List<String>): List<String> =
        if (items.isEmpty()) items else items.filterNot(::isNumericLike)

    /**
     * C: chips that must never reach the grid while a Chinese composition is active.
     *
     * A pinyin composition makes the engine return latin spell suggestions (`hangzhou`, `han`)
     * and digit literals (`9,898`). Drop those while preserving explicit LatinCandidates chips,
     * whose distinct indices distinguish English choices from the engine's pinyin echo.
     */
    fun dropCompositionNoisePairs(
        items: List<Pair<String, Int>>,
        composing: Boolean,
    ): List<Pair<String, Int>> {
        if (!composing || items.isEmpty()) return items
        return items.filterNot { (text, index) ->
            isNumericLike(text) || (isPureLatin(text) && !LatinCandidates.isLatinIndex(index))
        }
    }

    /** Preserve commit semantics for whole readings, contractions and explicitly typed chips. */
    fun pinnedIndex(position: Int, originalIndex: Int?): Int {
        val fallback = -100_000 - position
        val index = originalIndex ?: return fallback
        return when {
            FocusedOptions.isEdit(index) || isExpandedReading(index) -> index
            isContractionIndex(index) || LatinCandidates.isLatinIndex(index) -> index
            else -> fallback
        }
    }

    /** String-only variant of [dropCompositionNoisePairs], for paged sources. */
    fun dropCompositionNoise(items: List<String>, composing: Boolean): List<String> {
        if (!composing || items.isEmpty()) return items
        return items.filterNot { isNumericLike(it) || isPureLatin(it) }
    }

    /**
     * Chinese composition filter: when this page holds Chinese candidates, drop the pure-latin
     * spill (English t9 words, latin spell suggestions). A page that is entirely latin — the
     * English composition case — is returned untouched, so english input keeps working.
     */
    fun dropLatinWhenChinesePairs(items: List<Pair<String, Int>>): List<Pair<String, Int>> {
        if (items.none { hasCjk(it.first) }) return items
        return items.filterNot { isPureLatin(it.first) }
    }

    /** String-only variant of [dropLatinWhenChinesePairs], for paged sources. */
    fun dropLatinWhenChinese(items: List<String>): List<String> {
        if (items.none { hasCjk(it) }) return items
        return items.filterNot { isPureLatin(it) }
    }

    /**
     * D4-A: the remaining code as the engine can query it.
     *
     * A pinyin preedit keeps its syllable separators while composing (`shu chu`), and
     * [org.fcitx.fcitx5.android.input.bar.PreeditRemainder.afterLastHanzi] only rewrites the text
     * after a Han character — a pure pinyin preedit comes back untouched, spaces included. The
     * native remainder query takes letters and the `'` separator only, so the window normalises
     * once here: drop everything else and lower-case for a stable query key.
     */
    fun pinyinQuery(text: String): String {
        if (text.isEmpty()) return ""
        val out = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch in 'a'..'z' -> out.append(ch)
                ch in 'A'..'Z' -> out.append(ch.lowercaseChar())
                ch == '\'' -> out.append(ch)
            }
        }
        return out.toString()
    }
}
