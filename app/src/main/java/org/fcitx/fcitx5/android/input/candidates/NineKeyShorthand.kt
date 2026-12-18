/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

/** Readable initials for digit runs that have no full-syllable segmentation (2.5). */
internal object NineKeyShorthand {

    private val KNOWN = mapOf("97" to "zs")

    fun initials(buffer: String, syllables: NineKeySyllables): String {
        KNOWN[buffer]?.let { return it }
        val letters = StringBuilder(buffer.length)
        for (digit in buffer) {
            var best: NineKeySyllables.Entry? = null
            for (code in syllables.codes()) {
                if (code.firstOrNull() != digit) continue
                for (entry in syllables.entries(code)) {
                    if (best == null || entry.frequency > best.frequency) best = entry
                }
            }
            val initial = best?.syllable?.firstOrNull() ?: return ""
            letters.append(initial)
        }
        return letters.toString()
    }
}
