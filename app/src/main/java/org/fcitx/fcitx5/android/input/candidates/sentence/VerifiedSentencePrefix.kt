/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.sentence

import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner

internal data class VerifiedSentencePrefix(
    val text: String,
    private val code: String,
    val remaining: String,
) {
    fun matchesComposition(composition: String?): Boolean {
        if (composition == null || !composition.all { it in 'a'..'z' || it == ' ' || it == '\'' }) return false
        if (composition.filter { it in 'a'..'z' } != code) return false
        val plan = planFor(composition)
        return plan.reseat && plan.remainder.filter { it in 'a'..'z' } == remaining
    }

    // An isolated onset is not a complete syllable. Only an independently
    // verified dictionary prefix can authorize this exception.
    fun planFor(composition: String): CommitRemainderPlanner.Plan {
        if (remaining.length == 1 && remaining[0] in "bpmfdtlkhjqxzcswy" &&
            composition.filter { it in 'a'..'z' } == code && code.endsWith(remaining)) {
            return CommitRemainderPlanner.Plan(remaining, listOf(CommitRemainderPlanner.Op.SetComposing(remaining)),
                true, "verified-onset")
        }
        return CommitRemainderPlanner.plan(composition, text)
    }

    companion object {
        /** The dictionary must cover the leading syllables and leave at least two to select. */
        fun find(
            anchor: String,
            code: String,
            readingOf: (String) -> String?,
        ): VerifiedSentencePrefix? {
            val syllables = CommitRemainderPlanner.syllablesOf(code) ?: return null
            if (syllables.size != anchor.length || anchor.any { it !in '㐀'..'鿿' }) return null
            val compact = syllables.joinToString("")
            for (length in (anchor.length - 2) downTo 2) {
                val word = anchor.take(length)
                val reading = readingOf(word) ?: continue
                if (CommitRemainderPlanner.syllablesOf(reading) != syllables.take(length)) continue
                return VerifiedSentencePrefix(word, compact, syllables.drop(length).joinToString(""))
            }
            return null
        }
    }
}
