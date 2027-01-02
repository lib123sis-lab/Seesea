/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences

/**
 * Width-proportional keyboard height.
 *
 * The keys area is sized from the screen width instead of the screen height so that a tall
 * phone does not get a giant keyboard or a short window an unusably flat one. The result is
 * always kept inside [MIN_RATIO]..[MAX_RATIO] of the width, which both bounds the reachable
 * keys and keeps the keyboard from swallowing the host application.
 *
 * [scale] is the user-facing three-tier multiplier (0.9 / 1.0 / 1.1). The middle tier maps to
 * [BASE_RATIO]; the band clamp absorbs the slight overshoot of the outer tiers.
 */
object KeyboardHeightPolicy {
    /** Compact tier: 90% of the base height, clamped to 42% of the screen width. */
    const val SCALE_COMPACT = TypingPreferences.COMPACT_KEYBOARD_HEIGHT_SCALE

    /** Default tier: 100% of the base height, i.e. 47% of the screen width. */
    const val SCALE_DEFAULT = TypingPreferences.DEFAULT_KEYBOARD_HEIGHT_SCALE

    /** Roomy tier: 110% of the base height, clamped to 52% of the screen width. */
    const val SCALE_ROOMY = TypingPreferences.ROOMY_KEYBOARD_HEIGHT_SCALE

    /** The three values offered by the settings screen. */
    val SCALES = TypingPreferences.keyboardHeightScales

    /** Height of the middle tier, expressed as a fraction of the screen width. */
    const val BASE_RATIO = 0.47f

    /** Smallest allowed height, as a fraction of the screen width. */
    const val MIN_RATIO = 0.42f

    /** Largest allowed height, as a fraction of the screen width. */
    const val MAX_RATIO = 0.52f

    /**
     * Height in dp for a screen [screenWidthDp] wide and a user [scale] tier.
     *
     * A non-positive width or a non-finite/non-positive scale yields the safe fallback
     * (0 dp / [SCALE_DEFAULT]) instead of propagating garbage into the layout.
     */
    fun heightDp(screenWidthDp: Int, scale: Float): Int {
        if (screenWidthDp <= 0) return 0
        val safeScale = if (scale.isFinite() && scale > 0f) scale else SCALE_DEFAULT
        val ratio = (BASE_RATIO * safeScale).coerceIn(MIN_RATIO, MAX_RATIO)
        return (screenWidthDp * ratio).roundToInt()
    }
}
