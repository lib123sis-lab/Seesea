/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

/** The original list index survives visual row breaks. */
data class GridCell(val text: String, val index: Int, val span: Int)

/** Both layouts pack whole words in input order without backfilling gaps. */
object CandidateGrid {
    // Twelfths represent halves, thirds and quarters without rounding a word to the next row.
    const val WORD_UNITS = 12
    const val MIN_WORD_UNITS = 3

    internal fun packedSpan(width: Int, available: Int, units: Int): Int {
        if (available <= 0) return MIN_WORD_UNITS.coerceAtMost(units)
        val needed = wordSpan(width, available, units)
        return when (needed) {
            in 1..3 -> 3
            5 -> 6
            7 -> 8
            10, 11 -> 12
            else -> needed
        }.coerceAtMost(units)
    }

    internal fun wordSpan(width: Int, available: Int, columns: Int): Int {
        if (available <= 0 || columns <= 1) return 1
        return ((width.toLong() * columns + available - 1) / available).toInt().coerceIn(1, columns)
    }

    internal fun rowStarts(spans: List<Int>, columns: Int): List<Int> = buildList {
        var used = 0
        spans.forEachIndexed { index, span ->
            if (used == 0 || used + span > columns) {
                add(index)
                used = 0
            }
            used += span
        }
    }

    const val MIN_COLUMNS = 3
    const val PORTRAIT_COLUMNS = MIN_COLUMNS
    // Leave room for rounding all cells to whole pixels on the same row.
    internal fun flexCellFraction(columns: Int): Float = 0.99f / columns

    /**
     * Build the grid for [texts].
     *
     * Cells keep the input order ([GridCell.index] == list position, **no sorting**) and always
     * span one column. Wrapping is left to the layout manager: `columns` cells fill a row, and the
     * last row may be partial. Emoji chips are moved (stably) behind every other cell so they
     * occupy the tail of the grid.
     */
    fun buildGrid(texts: List<String>, columns: Int): List<GridCell> {
        if (columns <= 0 || texts.isEmpty()) return emptyList()
        val order = emojiLastOrder(texts)
        val out = ArrayList<GridCell>(order.size)
        for (position in order.indices) {
            val index = order[position]
            out += GridCell(texts[index], index, 1)
        }
        return out
    }

    /**
     * True when [text] is an emoji chip rather than a word.
     *
     * Only pictographic code points (plus the variation selector, ZWJ and skin tone modifiers) are
     * accepted, so punctuation, latin words and Chinese text never move to the tail.
     */
    fun isEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasEmoji = false
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            when {
                isEmojiCore(codePoint) -> hasEmoji = true
                codePoint == 0xFE0F || codePoint == 0x200D ||
                    codePoint in 0x1F3FB..0x1F3FF -> Unit
                else -> return false
            }
            i += Character.charCount(codePoint)
        }
        return hasEmoji
    }

    /** Indices of [texts] with emoji moved (stably) behind every other cell. */
    fun emojiLastOrder(texts: List<String>): IntArray {
        val words = ArrayList<Int>(texts.size)
        val emojis = ArrayList<Int>(2)
        texts.forEachIndexed { index, text ->
            if (isEmoji(text)) emojis += index else words += index
        }
        if (emojis.isEmpty()) return IntArray(texts.size) { it }
        words += emojis
        return words.toIntArray()
    }

    private fun isEmojiCore(codePoint: Int): Boolean =
        codePoint in 0x1F000..0x1FAFF || // emoticons, symbols, pictographs, transport
            codePoint in 0x2600..0x27BF || // misc symbols, dingbats
            codePoint in 0x2B00..0x2BFF // arrows / geometric shapes used by emoji

    /** Number of grid rows needed for [total] cells. */
    fun rowCount(total: Int, columns: Int): Int {
        if (total <= 0 || columns <= 0) return 0
        return (total + columns - 1) / columns
    }

    /**
     * A finished list can use wider cells when the preferred grid leaves one or two items
     * alone on the last row. Keep the original number of rows and use the widest feasible
     * column count within the preferred layout first. A caller can allow additional
     * columns when the measured labels fit without shrinking the text.
     */
    fun terminalColumns(total: Int, preferred: Int, maximum: Int = preferred): Int {
        if (preferred < MIN_COLUMNS || total <= preferred) return preferred
        val last = total % preferred
        if (last == 0 || last >= MIN_COLUMNS) return preferred
        val rows = rowCount(total, preferred)
        for (columns in preferred - 1 downTo MIN_COLUMNS) {
            if (rowCount(total, columns) != rows) break
            val tail = total % columns
            if (tail == 0 || tail >= MIN_COLUMNS) return columns
        }
        for (columns in preferred + 1..maximum) {
            val tail = total % columns
            if (tail == 0 || tail >= MIN_COLUMNS) return columns
        }
        return preferred
    }

    /**
     * Number of pages for [total] cells: rows divided by [rowsPerPage]. A page is one screenful
     * of rows, so the count always follows the grid that is actually drawn instead of the engine
     * candidate total (which is what produced "1/8" next to a handful of visible cells).
     */
    fun pageCount(total: Int, columns: Int, rowsPerPage: Int): Int {
        if (total <= 0 || columns <= 0 || rowsPerPage <= 0) return 1
        val rows = rowCount(total, columns)
        return (rows + rowsPerPage - 1) / rowsPerPage
    }

    /** Zero-based page holding [position]. */
    fun pageOf(position: Int, columns: Int, rowsPerPage: Int): Int {
        if (position <= 0 || columns <= 0 || rowsPerPage <= 0) return 0
        return (position / columns) / rowsPerPage
    }

    /** First cell of the row containing [position]. */
    fun rowStart(position: Int, columns: Int): Int {
        if (position <= 0 || columns <= 0) return 0
        return position - position % columns
    }
}
