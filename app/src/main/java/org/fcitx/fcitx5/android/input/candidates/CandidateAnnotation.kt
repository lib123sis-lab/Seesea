// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Readings are indexed by code point. Android Layout positions and spans use UTF-16. */
internal data class CandidateAnnotation(val start: Int, val end: Int, val syllable: String) {
    companion object {
        fun align(text: String, readings: List<String>, offset: Int = 0): List<CandidateAnnotation> {
            val result = ArrayList<CandidateAnnotation>(readings.size)
            var at = 0
            for (reading in readings) {
                if (at >= text.length) return emptyList()
                val next = at + Character.charCount(text.codePointAt(at))
                if (reading.isNotEmpty()) result.add(CandidateAnnotation(at + offset, next + offset, reading))
                at = next
            }
            return if (at == text.length) result else emptyList()
        }
    }
}
