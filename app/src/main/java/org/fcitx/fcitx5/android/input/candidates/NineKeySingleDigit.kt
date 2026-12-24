/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

/**
 * Candidates for the first digit of a nine-key run: characters whose pinyin starts with one of the
 * letters carried by that digit. While no letter has been picked in the left column the whole key
 * is searched (2 -> a/b/c), so a single key still yields a full strip; picking a letter narrows it.
 */
internal object NineKeySingleDigit {

    /**
     * How many characters one key offers before the user has picked a letter. A single key is
     * ambiguous across three letters, and the strip's expanded page should not stop at the first
     * screen: 56 keeps the direct characters first while still covering the deeper page.
     */
    const val CANDIDATE_LIMIT = 56

    fun lettersFor(digit: Char): String = when (digit) {
        '2' -> "abc"
        '3' -> "def"
        '4' -> "ghi"
        '5' -> "jkl"
        '6' -> "mno"
        '7' -> "pqrs"
        '8' -> "tuv"
        '9' -> "wxyz"
        else -> ""
    }

    // First two shipped hits plus everyday initials. No asset reads, model
    // initialization or word-index lock on the first frame of a cold process.
    private val starters = listOf(
        "阿啊不把吧出吃", "额饿的都到对多大", "火化和好干给还个", "几井了就来看可里",
        "哦嗯你那吗能没么", "十士是去上说让什", "填天他她听太", "一我在有要也这"
    ).map { row -> row.map { it.toString() } }

    fun firstFrame(digit: Char, selectedLetter: Char?): List<String> {
        if (selectedLetter != null) return SingleSyllableChars.frequentLetters(selectedLetter.toString())
        return starters.getOrNull(digit - '2').orEmpty()
    }

    fun candidates(
        digit: Char,
        selectedLetter: Char?,
        syllables: NineKeySyllables,
        characters: NineKeyCharacters,
        limit: Int = CANDIDATE_LIMIT,
        codes: Collection<String> = syllables.codes(),
    ): List<String> {
        val letters = lettersFor(digit)
        if (letters.isEmpty()) return emptyList()
        val wanted = if (selectedLetter != null && selectedLetter in letters) {
            selectedLetter.toString()
        } else {
            letters
        }
        val hits = ArrayList<Pair<Double, String>>()
        for (code in codes) {
            if (code.firstOrNull() != digit) continue
            for (entry in syllables.entries(code)) {
                val initial = entry.syllable.firstOrNull() ?: continue
                if (initial !in wanted) continue
                characters.entries(code).take(4).forEachIndexed { rank, char ->
                    hits += (entry.frequency.toDouble() / (rank + 1)) to char
                }
            }
        }
        // #1: a one-letter syllable (a/o/e) is both a complete syllable and a key letter, so its
        // characters are the most literal answer for the key. Plain frequency ranking buries 「啊」
        // behind common characters such as 不/比/布; pin those characters first so 2 always shows
        // 阿/啊 before the long tail. Only while the key or that letter is selected.
        // #4 (rare-character ordering): only the first two shipped characters are pinned
        // (阿/啊, 额/饿); takers beyond that (锕/嗄/錒) are rare and used to crowd out common
        // words in the first screen. They still come back through the frequency tail.
        val direct = ArrayList<String>(2)
        syllables.entries(digit.toString()).forEach { entry ->
            if (entry.syllable.length != 1) return@forEach
            if (entry.syllable[0] !in wanted) return@forEach
            characters.entries(entry.code).take(2).forEach { direct += it }
        }
        return (direct + hits.sortedByDescending { it.first }.map { it.second })
            .distinct()
            .take(limit)
    }
}
