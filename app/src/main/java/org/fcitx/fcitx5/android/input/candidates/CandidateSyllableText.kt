/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

/**
 * Display-only formatting shared by the candidate strip and the bar.
 *
 * None of these helpers commit text or mutate state: they turn the live nine-key pinyin preedit
 * into the `ni|hao` presentation requested for item 33, shorten over-long words for one chip
 * (item 39) and build the expanded pager label (item 40), so all three rules stay unit-testable
 * without inflating a RecyclerView.
 */
object CandidateSyllableText {

    /** Item 33: thin bar between syllables; a caller may pass a different separator. */
    const val SEPARATOR: String = "|"

    /** Item 39: appended to a chip that cannot show its whole word. */
    const val ELLIPSIS: String = "\u2026"

    /** Item 40: the expanded candidate pager uses the same page size as UnboundedCandidatesPagingSource. */
    const val PAGE_SIZE: Int = 48

    /** Item 39: longer words cannot stay readable even after AutoScale shrinks them. */
    const val MAX_CHIP_CODE_POINTS: Int = 10

    /** The longest pinyin syllable (`zhuang`/`chuang`) is six letters. */
    private const val MAX_SYLLABLE_LENGTH = 6
    private val SYLLABLE_DELIMITERS = charArrayOf(' ', '|', '\'', '\u00b7', '\t')

    /**
     * Item 33: format a nine-key pinyin preedit such as `ni hao` for display.
     *
     * Returns null unless there are at least two pinyin syllables, so a single syllable, English
     * text and any other composition keep their plain presentation.
     */
    fun separated(preedit: String?, separator: String = SEPARATOR): String? {
        val syllables = syllables(preedit) ?: return null
        return syllables.joinToString(separator)
    }

    /** The pinyin syllables of [preedit], or null when this is not a multi-syllable pinyin run. */
    fun syllables(preedit: String?): List<String>? {
        if (preedit.isNullOrBlank()) return null
        val parts = preedit.split(*SYLLABLE_DELIMITERS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        if (parts.any { part -> part.length > MAX_SYLLABLE_LENGTH || part.any { !it.isLetter() } }) {
            return null
        }
        return parts
    }

    /**
     * Items 33/36: the visible content of the empty-candidate chip.
     *
     * A multi-syllable preedit becomes `ni|hao`, a single syllable stays as typed, then the raw
     * digit run is the last readable fallback. When a composition exists but nothing is
     * formattable the chip shows the placeholder instead of going blank; a null composition has
     * no chip at all.
     */
    fun placeholder(preedit: String?, digitFallback: String?): String? {
        separated(preedit)?.let { return it }
        preedit?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        digitFallback?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return if (preedit != null || digitFallback != null) ELLIPSIS else null
    }

    /**
     * Item 39: shorten [text] for a chip without cutting a surrogate pair in half.
     *
     * The result always stays within [maxCodePoints]; the ellipsis itself counts as one code point.
     */
    fun ellipsize(text: String, maxCodePoints: Int = MAX_CHIP_CODE_POINTS): String {
        if (maxCodePoints <= 0) return ELLIPSIS
        val count = Character.codePointCount(text, 0, text.length)
        if (count <= maxCodePoints) return text
        // Reserve one slot for the ellipsis so the whole result stays within the budget.
        val end = text.offsetByCodePoints(0, maxCodePoints - 1)
        return text.substring(0, end) + ELLIPSIS
    }

    /** Item 40: pages needed to show [total] candidates in the expanded pager. */
    fun pageCount(total: Int, pageSize: Int = PAGE_SIZE): Int {
        if (total <= 0 || pageSize <= 0) return 1
        return (total + pageSize - 1) / pageSize
    }

    /** Item 40: `current/pageCount` label; single-page lists show `1/1` for consistency. */
    fun pageLabel(page: Int, pageCount: Int): String? {
        if (pageCount <= 0) return null
        val current = page.coerceIn(1, pageCount)
        return "$current/$pageCount"
    }
}
