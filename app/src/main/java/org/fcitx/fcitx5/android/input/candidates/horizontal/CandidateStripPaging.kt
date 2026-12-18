/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

/**
 * G79: page arithmetic for the candidate strip itself.
 *
 * The strip's "1/N" label used to borrow N from [ExpandedPageState] (the dropdown grid, whose
 * page size is `columns × rows` and whose item count includes the keyboard's debounced deep-scan
 * extras). A nine-key run such as `zheshenkuaile` therefore showed "1/18" above two chips that
 * the strip actually holds. The two counters measure different surfaces and must not be mixed.
 *
 * The strip pages by the number of chips it fits per page (`CandidateStripCapacity.capacity`),
 * so its denominator is `ceil(total / capacity)`.
 *
 * Pure and integer-only so it can be tested on the JVM.
 */
internal object CandidateStripPaging {

    /**
     * Pages needed to show [total] strip candidates at [capacity] chips per page.
     *
     * `total <= 0` (no candidates yet) and `capacity <= 0` (no measurable strip width, or an
     * engine-backed run that has not published a total) both report a single page: a label like
     * "1/0" or a denominator derived from a zero capacity would be worse than no label at all.
     * A single-page list also reports 1, which lets the bar hide the indicator instead of
     * painting a pointless "1/1".
     */
    fun pageCount(total: Int, capacity: Int): Int {
        if (total <= 0 || capacity <= 0) return 1
        return (total + capacity - 1) / capacity
    }
}
