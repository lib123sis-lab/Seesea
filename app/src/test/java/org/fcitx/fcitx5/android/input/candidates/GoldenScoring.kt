package org.fcitx.fcitx5.android.input.candidates

/**
 * Scoring rules for the golden fixture, kept in one place so the semantics are
 * readable and testable instead of being inlined in the harness.
 *
 * The fixture documents four columns: `pinyin`, expected top-1, acceptable
 * top-3 words, category. So:
 *  - a **top-1 hit** means the expected word is literally first;
 *  - a **top-3 hit** means *any* acceptable word sits in the first three slots.
 *
 * The second rule used to be implemented as "the expected word is in the first
 * three slots", which is stricter than the fixture promises: when the ranker
 * surfaces a synonym that the fixture already marked acceptable, the fixture
 * says that is a top-3 hit. Both harnesses (`CandidateGoldenTest` and
 * `tools/eval/topk.mjs`) now follow the documented rule.
 */
internal object GoldenScoring {

    /** Words that satisfy the fixture for one row; the expected word always counts. */
    fun acceptableWords(expected: String, acceptable: List<String>): Set<String> =
        if (acceptable.isEmpty()) setOf(expected) else (acceptable + expected).toSet()

    fun isTop1Hit(expected: String, ranked: List<String>): Boolean =
        ranked.firstOrNull() == expected

    fun isTop3Hit(expected: String, acceptable: List<String>, ranked: List<String>): Boolean {
        val accepted = acceptableWords(expected, acceptable)
        return ranked.take(3).any { it in accepted }
    }
}
