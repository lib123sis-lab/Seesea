/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */
package org.fcitx.fcitx5.android.input.candidates

/**
 * m04100: candidate chips must never render as an empty pill.
 *
 * A chip is a plain TextView, so a candidate whose text carries no visible code point (an empty
 * engine string, a stray space, a zero-width joiner or a lone combining mark) shows up as what
 * users describe as 「几乎空白的 chip」 — and because it still occupies a slot, the real first
 * candidate is pushed to the second position. The strip therefore drops such entries before it
 * hands the arrays to the adapter, keeping texts and native indices aligned so taps still commit
 * the candidate the user sees.
 */
internal object CandidateChipText {

    /**
     * Whether [text] can draw something in a chip.
     *
     * Whitespace, Unicode format characters (ZWSP, ZWJ, word joiner, BOM …) and non-spacing
     * marks render nothing on their own; a text made only of those is invisible. Everything else
     * — CJK, Latin, emoji, symbols — is kept untouched.
     */
    fun isRenderable(text: String): Boolean {
        if (text.isEmpty()) return false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!Character.isWhitespace(cp) &&
                !Character.isSpaceChar(cp) &&
                Character.getType(cp) != Character.FORMAT.toInt() &&
                Character.getType(cp) != Character.NON_SPACING_MARK.toInt()
            ) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }

    /**
     * Drops every candidate that would render as an empty chip.
     *
     * @return the filtered texts and their matching native indices; the input pair is returned
     *   unchanged when nothing has to be dropped or when the arrays are already misaligned (the
     *   caller keeps its own invariant checks).
     */
    fun dropInvisible(texts: Array<String>, indices: IntArray): Pair<Array<String>, IntArray> {
        if (texts.size != indices.size) return texts to indices
        val keep = texts.indices.filter { isRenderable(texts[it]) }
        if (keep.size == texts.size) return texts to indices
        return Array(keep.size) { texts[keep[it]] } to IntArray(keep.size) { indices[keep[it]] }
    }
}
