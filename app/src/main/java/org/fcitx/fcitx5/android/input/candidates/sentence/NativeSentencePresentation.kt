/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.sentence

internal data class NativeSentencePresentation(
    val anchor: String,
    val words: List<String>,
    val unsupported: Set<String>,
    val supportedReadings: Set<String> = emptySet(),
    val weakerThanAnchor: Set<String> = emptySet(),
    val verifiedPrefix: VerifiedSentencePrefix? = null,
) {
    fun preferredPrefix(nativeWords: Sequence<String>): String? {
        if (unsupported.isEmpty()) return null
        var preferred: String? = null
        var anchorPresent = false
        for (word in nativeWords) {
            if (word == anchor) {
                anchorPresent = true
            } else if (word.isNotEmpty() && anchor.startsWith(word) &&
                word.length > (preferred?.length ?: 0)
            ) {
                preferred = word
            }
        }
        return preferred.takeIf { anchorPresent }
    }

    /** Keep the first row focused when a complete native sentence has no useful native prefix. */
    fun focusedFirstPage(renderedWords: List<String>, nativeWords: Sequence<String>): Set<String>? {
        // A later scorer can move a better word above the native anchor.
        // Filtering to the old anchor here would hide the new winner on the
        // bar and make it appear as the first unseen item in the dropdown.
        if (renderedWords.firstOrNull() != anchor || renderedWords.none { it in weakerThanAnchor }) return null
        if (preferredPrefix(nativeWords) != null) return null
        return supportedReadings
    }

    companion object {
        val Empty = NativeSentencePresentation("", emptyList(), emptySet())

        fun fromExactReadings(
            nativeSentences: List<String>,
            supplements: List<String>,
            supportsChangedPair: (String, String) -> Boolean,
        ): NativeSentencePresentation {
            val anchor = nativeSentences.firstOrNull() ?: return Empty
            val backups = nativeSentences.drop(1) + supplements
            val (supported, unsupported) = backups.partition { supportsChangedPair(anchor, it) }
            return NativeSentencePresentation(
                anchor = anchor,
                words = supplements,
                unsupported = unsupported.toSet(),
                supportedReadings = (listOf(anchor) + supported).toSet(),
                weakerThanAnchor = unsupported.filter { supportsChangedPair(it, anchor) }.toSet(),
            )
        }
    }
}
