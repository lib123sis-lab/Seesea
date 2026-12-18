/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.horizontal

/**
 * U4: width budget for the horizontal candidate strip.
 *
 * The first candidate is the one the user reads before committing, so it must be allowed to keep
 * its whole content width instead of being squeezed into an equal slot and shrunk/ellipsized. On a
 * narrow screen it may still not take the whole strip: it is capped at 60% and the rest of the row
 * goes to the remaining candidates, split evenly.
 *
 * Both functions are pure integer maths so the layout rule can be tested on the JVM without
 * inflating a RecyclerView. They live in an object (the same shape as [CandidateStripCapacity])
 * because the unit-test compile classpath does not carry top-level function metadata.
 */
internal object FirstCandidateWidth {

    /** Maximum share of the strip the first candidate may occupy: 60%. */
    const val MAX_FRACTION_NUMERATOR = 3
    const val MAX_FRACTION_DENOMINATOR = 5

    /**
     * Width (px) reserved for the first candidate.
     *
     * @param contentWidth the chip's natural width, including its own padding
     * @param screenWidth width available to the whole strip
     * @return the content width, capped to 60% of [screenWidth]; 0 when there is no candidate
     */
    fun firstWidth(contentWidth: Int, screenWidth: Int): Int {
        if (contentWidth <= 0) return 0
        if (screenWidth <= 0) return contentWidth
        // ceil(0.6 * screenWidth) keeps the cap generous enough for odd pixel widths.
        val cap = (screenWidth * MAX_FRACTION_NUMERATOR + MAX_FRACTION_DENOMINATOR - 1) /
            MAX_FRACTION_DENOMINATOR
        return contentWidth.coerceAtMost(cap)
    }

    /**
     * Width (px) left for each candidate after the first one.
     *
     * A non-positive [restCount] means there is nothing to distribute. When the first chip takes the
     * whole cap and many candidates follow, the result can become very small, but it is never made
     * negative: the strip then simply overflows horizontally like it did before instead of producing
     * a zero-width item.
     */
    fun restWidth(screenWidth: Int, firstWidth: Int, restCount: Int): Int {
        if (restCount <= 0) return 0
        val remaining = (screenWidth - firstWidth).coerceAtLeast(0)
        return remaining / restCount
    }
}

/** Maximum share of the strip the first candidate may occupy: 60%. */
internal const val FIRST_CANDIDATE_MAX_FRACTION_NUMERATOR =
    FirstCandidateWidth.MAX_FRACTION_NUMERATOR
internal const val FIRST_CANDIDATE_MAX_FRACTION_DENOMINATOR =
    FirstCandidateWidth.MAX_FRACTION_DENOMINATOR

/**
 * Width (px) reserved for the first candidate.
 *
 * Thin top-level alias so production code can keep calling the plain function while unit tests use
 * [FirstCandidateWidth.firstWidth].
 */
internal fun firstWidth(contentWidth: Int, screenWidth: Int): Int =
    FirstCandidateWidth.firstWidth(contentWidth, screenWidth)

/**
 * Width (px) left for each candidate after the first one.
 */
internal fun restWidth(screenWidth: Int, firstWidth: Int, restCount: Int): Int =
    FirstCandidateWidth.restWidth(screenWidth, firstWidth, restCount)
