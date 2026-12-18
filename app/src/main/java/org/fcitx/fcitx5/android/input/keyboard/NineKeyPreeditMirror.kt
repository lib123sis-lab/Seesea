/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules

/**
 * Item 67: the engine hands back "committed hanzi + leftover digits" as an ordinary preedit.
 * Everything after the last hanzi is what the user can still pick, so the local digit run must be
 * rebuilt from exactly that tail (a pure digit run is mirrored verbatim).
 */
object NineKeyPreeditMirror {

    /** Digits that still belong to the composition, capped by the decoder budget. */
    fun remainingDigits(text: CharSequence, maxDigits: Int = NineKeyCandidateRules.MAX_DIGITS): String {
        val lastHan = text.indexOfLast { it.code in 0x4E00..0x9FFF }
        val tail = if (lastHan >= 0) text.subSequence(lastHan + 1, text.length) else text
        val digits = buildString(tail.length) {
            for (c in tail) if (c in '2'..'9') append(c)
        }
        return digits.take(maxDigits)
    }

    /** True when the preedit already contains a committed hanzi, i.e. the run was consumed. */
    fun hasCommittedText(text: CharSequence): Boolean =
        text.any { it.code in 0x4E00..0x9FFF }
}
