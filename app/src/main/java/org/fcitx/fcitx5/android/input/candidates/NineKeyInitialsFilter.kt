package org.fcitx.fcitx5.android.input.candidates

/**
 * m02501 C: pure validation/matching for a left-column tap.
 *
 * The column hands back either a letter (`g`/`h`/`i` after one digit) or a split's initials
 * (`gb` for `gan ba`). The keyboard must turn that tap into a filter that really changes the
 * candidate page instead of only changing the highlight; keeping the rules here makes the
 * behaviour testable without a keyboard instance.
 */
internal object NineKeyInitialsFilter {

    /** A selected split may have completions, but its existing syllable boundaries are fixed. */
    fun matchesSegmentation(reading: String?, selectedSyllables: List<String>): Boolean {
        if (reading.isNullOrBlank() || selectedSyllables.isEmpty()) return false
        val syllables = splitReading(reading)
        return syllables.size >= selectedSyllables.size &&
            selectedSyllables.indices.all { syllables[it] == selectedSyllables[it] }
    }

    /** Checks a candidate's complete reading against the syllables in its digit span. */
    fun matchesExactSegmentation(reading: String?, syllables: List<String>): Boolean =
        !reading.isNullOrBlank() && splitReading(reading) == syllables

    private fun splitReading(reading: String): List<String> =
        reading.split(' ', '\'', '-', ',').filter(String::isNotEmpty)

    /**
     * Canonical filter token for [initials] against the digit run [buffer].
     *
     * Letters are lowercased and separators dropped. The tap is rejected (empty result) when it
     * is empty, longer than the run, or asks for a letter the corresponding digit key cannot
     * produce (a stale column from the previous composition). An empty token means "no filter".
     */
    fun apply(buffer: String, initials: String): String {
        if (buffer.isEmpty() || initials.isEmpty()) return ""
        val cleaned = buildString(initials.length) {
            for (ch in initials) {
                when (ch) {
                    in 'a'..'z' -> append(ch)
                    in 'A'..'Z' -> append(ch.lowercaseChar())
                    ' ', '\'', '-' -> Unit
                    else -> return ""
                }
            }
        }
        if (cleaned.isEmpty() || cleaned.length > buffer.length) return ""
        for (i in cleaned.indices) {
            val letters = lettersOf(buffer[i]) ?: return ""
            if (cleaned[i] !in letters) return ""
        }
        return cleaned
    }

    private fun lettersOf(digit: Char): String? = when (digit) {
        '2' -> "abc"
        '3' -> "def"
        '4' -> "ghi"
        '5' -> "jkl"
        '6' -> "mno"
        '7' -> "pqrs"
        '8' -> "tuv"
        '9' -> "wxyz"
        else -> null
    }

    /**
     * Whether a candidate reading matches a filter token.
     *
     * Tokens are matched in both common shapes: compact pinyin prefix (`ganba`) for a split tap,
     * and word initials (`hb` for `hao'ba`) for a letter tap. A blank filter matches everything.
     */
    fun matches(reading: String?, filter: String): Boolean {
        if (filter.isEmpty()) return true
        if (reading.isNullOrBlank()) return false
        val compact = buildString(reading.length) {
            for (ch in reading) {
                when (ch) {
                    in 'a'..'z' -> append(ch)
                    in 'A'..'Z' -> append(ch.lowercaseChar())
                    else -> Unit
                }
            }
        }
        if (compact.isEmpty()) return false
        if (compact.startsWith(filter)) return true
        val initials = buildString {
            for (syllable in reading.split(' ', '\'', '-', ',')) {
                val letter = syllable.firstOrNull { it in 'a'..'z' || it in 'A'..'Z' } ?: continue
                append(letter.lowercaseChar())
            }
        }
        return initials.isNotEmpty() && initials.startsWith(filter)
    }
}
