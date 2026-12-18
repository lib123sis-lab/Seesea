/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * Reading helpers shared by the nine-key ranking/left-column pipeline.
 *
 * The full-pinyin table stores syllables joined by an apostrophe (`qiao'qian`), while the
 * syllable table and the left column use spaces (`qiao qian`). Both separators are accepted
 * here so a split's initials can be compared against a candidate's reading without caring
 * which table produced it.
 */
internal object NineKeyReading {

    /** Compact initials of a reading: `qiao'qian` / `qiao qian` -> `qq`; null when empty. */
    fun initials(reading: String?): String? {
        if (reading.isNullOrBlank()) return null
        val out = StringBuilder(reading.length / 3 + 1)
        reading.split(' ', '\'').forEach { syllable ->
            val letter = syllable.firstOrNull { it in 'a'..'z' || it in 'A'..'Z' }
            if (letter != null) out.append(letter.lowercaseChar())
        }
        return out.toString().takeIf { it.isNotEmpty() }
    }

    /** First syllable of a reading, preserving the caller's separator style. */
    fun firstSyllable(reading: String?): String? {
        if (reading.isNullOrBlank()) return null
        val end = reading.indexOfFirst { it == ' ' || it == '\'' }
        val first = if (end < 0) reading else reading.substring(0, end)
        return first.takeIf { it.isNotBlank() }
    }
}
