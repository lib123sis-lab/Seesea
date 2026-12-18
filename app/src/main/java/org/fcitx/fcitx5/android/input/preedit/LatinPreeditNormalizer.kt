/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

/**
 * libime separates pinyin syllables with spaces, so an invalid syllable sequence shows up as
 * "d t" or "a ma p". When every non-empty space-separated segment is made of ASCII letters, the
 * spaces between those segments are noise: the user typed one continuous string and expects it
 * back verbatim ("hello", "iamamap").
 *
 * Leading/trailing spaces are kept. libime uses a trailing space to trigger the commit, and a
 * leading space can be meaningful in the editor. Repeated spaces between letters are removed.
 */
object LatinPreeditNormalizer {

    fun merge(text: String): String {
        if (text.length < 3) return text
        val segments = text.split(' ')
        val nonEmpty = segments.filter { it.isNotEmpty() }
        if (nonEmpty.size < 2) return text
        if (nonEmpty.any { part -> part.any { !it.isAsciiLetter() } }) return text

        val out = StringBuilder(text.length)
        var firstLetterSegment = -1
        var lastLetterSegment = -1
        for ((index, segment) in segments.withIndex()) {
            if (segment.isEmpty()) continue
            if (firstLetterSegment < 0) firstLetterSegment = index
            lastLetterSegment = index
        }
        for ((index, segment) in segments.withIndex()) {
            when {
                segment.isNotEmpty() -> out.append(segment)
                index < firstLetterSegment || index > lastLetterSegment -> out.append(' ')
                // empty segment between two letter segments: drop the space
            }
        }
        return out.toString()
    }

    /**
     * Composition variant: every segment made only of ASCII letters is joined, so libime's
     * syllable spaces never reach the client ("t b" -> "tb", "he llo" -> "hello",
     * "i am a map" -> "iamamap"). Non-letter segments and mixed text keep their spaces.
     */
    fun mergeComposition(text: String): String = mergeCompositionWithCursor(text, -1).first

    /** @return merged text plus merged cursor position for [mergeComposition]. */
    fun mergeCompositionWithCursor(text: String, cursor: Int): Pair<String, Int> {
        if (text.length < 3) return text to cursor
        val segments = text.split(' ')
        val letterSegments = segments.filter { it.isNotEmpty() }
        if (letterSegments.size < 2) return text to cursor
        if (letterSegments.any { part -> part.any { !it.isAsciiLetter() } }) return text to cursor
        val merged = mergeSegments(segments) ?: return text to cursor
        if (merged == text) return text to cursor
        if (cursor < 0) return merged to cursor
        val removedBefore = countRemovedSpaces(text, minOf(cursor, text.length))
        return merged to (minOf(cursor, text.length) - removedBefore)
    }

    /**
     * Decision used by `FcitxInputMethodService.commitText`: when the normalized payload equals
     * the client composition, the composition only needs to be finished instead of replaced.
     */
    data class CommitPlan(
        val payload: String,
        val payloadCursor: Int,
        val finishComposing: Boolean
    )

    fun commitPlan(
        text: String,
        cursor: Int,
        hasComposition: Boolean,
        composingText: String,
        nineKeyLocalPreedit: Boolean
    ): CommitPlan {
        if (nineKeyLocalPreedit) return CommitPlan(text, cursor, false)
        val (payload, payloadCursor) = mergeCompositionWithCursor(text, cursor)
        val finishComposing = hasComposition && composingText == payload
        return CommitPlan(payload, payloadCursor, finishComposing)
    }

    private fun mergeSegments(segments: List<String>): String? {        var firstLetterSegment = -1
        var lastLetterSegment = -1
        for ((index, segment) in segments.withIndex()) {
            if (segment.isEmpty()) continue
            if (firstLetterSegment < 0) firstLetterSegment = index
            lastLetterSegment = index
        }
        if (firstLetterSegment < 0) return null
        val out = StringBuilder()
        for ((index, segment) in segments.withIndex()) {
            when {
                segment.isNotEmpty() -> out.append(segment)
                index < firstLetterSegment || index > lastLetterSegment -> out.append(' ')
                // empty segment between two letter segments: drop the space
            }
        }
        return out.toString()
    }

    /** @return merged text plus merged cursor position. */
    fun mergeWithCursor(text: String, cursor: Int): Pair<String, Int> {
        val merged = merge(text)
        if (merged == text) return text to cursor
        if (cursor < 0) return merged to cursor
        // Only count the inter-letter spaces that were removed before the cursor; leading/trailing
        // spaces survive and must keep their offsets.
        val removedBefore = countRemovedSpaces(text, minOf(cursor, text.length))
        return merged to (minOf(cursor, text.length) - removedBefore)
    }

    /** Number of spaces strictly before [end] that [merge] removes. */
    private fun countRemovedSpaces(text: String, end: Int): Int {
        var removed = 0
        var i = 0
        while (i < end) {
            if (text[i] != ' ') {
                i++
                continue
            }
            var j = i
            while (j < end && text[j] == ' ') j++
            val hasLetterBefore = i > 0 && text[i - 1].isAsciiLetter()
            val hasLetterAfter = j < text.length && text[j].isAsciiLetter()
            if (hasLetterBefore && hasLetterAfter) removed += j - i
            i = j
        }
        return removed
    }

    private fun Char.isAsciiLetter(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z'
}
