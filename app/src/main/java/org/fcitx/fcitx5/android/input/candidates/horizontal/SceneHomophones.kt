// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CommonReadings.Matches

/** A sole low-frequency supplement is not evidence that a spelling is
 * unambiguous. Reuse the full-spelling lookup, never an approximate code.
 * Keep the established leader when present, the supplement beside it and
 * the remaining whole readings reachable. The five exact slots share one
 * ticket budget with initials, completions and spelling corrections. */
internal object SceneHomophones {
    inline fun enrich(
        matches: Matches, leader: String?, weight: (String) -> Int,
        packed: () -> List<String>, hidden: (String) -> Boolean,
    ): Matches {
        val supplement = matches.exact.singleOrNull() ?: return matches
        if (matches.contextual || weight(supplement) != 1) return matches
        val peers = packed()
        if (peers.isEmpty() || (peers.size == 1 && peers.first() == supplement)) return matches
        val choices = ArrayList<String>(5)
        if (leader != null && leader in peers && !hidden(leader)) choices.add(leader)
        if (supplement !in choices) choices.add(supplement)
        for (word in peers) {
            if (choices.size == 5) break
            if (word !in choices && !hidden(word)) choices.add(word)
        }
        return if (choices.size == 1) matches else matches.copy(exact = choices)
    }
}
