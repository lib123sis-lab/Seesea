// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyUsage

/** Capture before clearing preedit. Record only after a successful commit in the same learning session. */
internal class NineKeySelection private constructor(
    private val word: String, private val digits: String, private val spelling: String?
) {
    companion object {
        fun capture(word: String, digits: String) =
            NineKeySelection(word, digits, CommonReadings.current.commitSpelling(word, digits))
    }

    fun record(context: Context, skipped: List<String> = emptyList()) {
        if (digits.isEmpty()) return
        NineKeyUsage.record(digits, word)
        runCatching {
            val ranker = UserCandidateRanker.get(context)
            ranker.recordAsync(word, digits, UserCandidateRanker.Kind.SELECT, spelling)
            skipped.forEach { ranker.recordSkipAsync(digits, it) }
        }
    }
}
