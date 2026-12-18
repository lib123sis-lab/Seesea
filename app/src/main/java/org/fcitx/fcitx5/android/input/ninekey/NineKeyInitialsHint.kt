/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter

/**
 * Derives the letters a digit run stands for from the words that run actually produced.
 *
 * A nine-key run such as `249` cannot be split into syllables, so the left column used to echo
 * the digits. The words the local tables return for that run already carry their pinyin
 * (`不好用 = bu'hao'yong`), so their initials are the honest letter hint (`bhy`). Up to
 * [MAX_GROUPS] distinct groups are returned; the first one is what the run most likely means.
 */
internal object NineKeyInitialsHint {

    const val MAX_GROUPS = 3

    /** Keep existing mixed-run hints first, then offer distinct groups backed by real candidates. */
    fun mixedRows(run: String, literal: String?, reading: String?, groups: List<String>): List<String> {
        val rows = LinkedHashSet<String>()
        if (!literal.isNullOrBlank()) rows += literal
        if (!reading.isNullOrBlank()) rows += reading
        if (run.length in 2..3) {
            for (group in groups) {
                if (group.length == run.length && NineKeyInitialsFilter.apply(run, group) == group) rows += group
            }
        }
        return rows.take(MAX_GROUPS)
    }

    /** Compact initials of the candidates that have a pinyin in the full table. */
    fun fromCandidates(
        candidates: List<String>,
        pinyinOf: (String) -> String?,
        max: Int = MAX_GROUPS,
    ): List<String> {
        if (max <= 0) return emptyList()
        val groups = ArrayList<String>(max)
        val seen = HashSet<String>()
        for (word in candidates) {
            if (groups.size >= max) break
            val pinyin = pinyinOf(word) ?: continue
            val initials = compactInitials(pinyin)
            if (initials.length < 2) continue
            if (seen.add(initials)) groups += initials
        }
        return groups
    }

    /**
     * The groups to show for [run]: collect a wider window first so the repeated-run promotion
     * below can still surface `qq` when the first candidates happen to spell `ss`/`sq`.
     */
    fun forRun(
        candidates: List<String>,
        run: String,
        pinyinOf: (String) -> String?,
        max: Int = MAX_GROUPS,
    ): List<String> = prioritize(fromCandidates(candidates, pinyinOf, max * 2), run).take(max)

    /** `qiao'qian` -> `qq`; stray apostrophes/uppercase are tolerated. */
    fun compactInitials(pinyin: String): String {
        if (pinyin.isEmpty()) return ""
        val out = StringBuilder(pinyin.length)
        for (syllable in pinyin.split('\'')) {
            val first = syllable.firstOrNull() ?: continue
            if (first in 'a'..'z' || first in 'A'..'Z') {
                out.append(first.lowercaseChar())
            }
        }
        return out.toString()
    }

    /**
     * A run made of one repeated key (`77`) is the classic "which letters?" question; put the
     * groups that are themselves repetitions (`qq`, `ss`) first so the most likely meaning of
     * `qq` is visible without scrolling the candidate strip.
     */
    fun prioritize(hints: List<String>, run: String): List<String> {
        if (hints.size < 2 || !isRepeatedRun(run)) return hints
        val repeated = hints.filter { hint -> hint.length == run.length && hint.all { it == hint[0] } }
        if (repeated.isEmpty()) return hints
        return repeated + hints.filterNot { it in repeated }
    }

    /**
     * Stable partition of the candidate strip: for a repeated run (`77`) the first word of every
     * repetition group (`ss`, `qq`) is promoted, in first-seen order, without duplicating the
     * group; everything else keeps its original order. This surfaces `乔迁` (qq) instead of
     * burying it under further `ss` words.
     */
    fun preferRepeatedCandidates(
        candidates: List<String>,
        run: String,
        pinyinOf: (String) -> String?,
    ): List<String> {
        if (candidates.size < 2 || !isRepeatedRun(run)) return candidates
        val promoted = ArrayList<String>(candidates.size)
        val rest = ArrayList<String>(candidates.size)
        val promotedGroups = HashSet<String>()
        for (word in candidates) {
            val initials = pinyinOf(word)?.let { compactInitials(it) }
            val repeated = initials != null && initials.length == run.length &&
                initials.all { it == initials[0] }
            if (repeated && initials != null && promotedGroups.add(initials)) {
                promoted += word
            } else {
                rest += word
            }
        }
        if (promoted.isEmpty()) return candidates
        return promoted + rest
    }

    private fun isRepeatedRun(run: String): Boolean =
        run.length >= 2 && run.all { it == run[0] }
}
