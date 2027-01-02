/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection

/** Keep correction identity separate from segment and native commit spans. */
internal object NineKeyCorrections {
    fun merge(
        code: String, original: List<String>, hits: List<AdaptiveCorrection.Hit>,
        blocked: (String) -> Boolean, protected: (String) -> Boolean
    ): Pair<List<String>, List<AdaptiveCorrection.Hit>> {
        if (hits.isEmpty()) return original to emptyList()
        val eligible = hits.distinctBy { it.word }.filterNot {
            blocked(it.word) || (it.word in original && (!it.strong || it.word.length < 4))
        }
        val lead = eligible.firstOrNull() ?: return original to emptyList()
        val slot = when {
            !lead.strong -> 3
            code.length < 7 || original.firstOrNull()?.let(protected) == true -> 1
            else -> 0
        }
        val words = original.toMutableList()
        val added = mutableListOf<AdaptiveCorrection.Hit>()
        val old = words.indexOf(lead.word)
        if (old < 0) {
            words.add(slot.coerceAtMost(words.size), lead.word)
            added.add(lead)
        } else if (old > slot && lead.strong && !protected(lead.word)) {
            // A phrase recalled by the native page keeps its original commit span.
            words.add(slot, words.removeAt(old))
        }
        for (other in eligible.drop(1)) {
            if (other.word in words) continue
            words.add(5.coerceAtMost(words.size), other.word)
            added.add(other)
            break
        }
        return words to added
    }
}
