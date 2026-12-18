// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyExactReading
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyExpandedExtras
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.ninekey.NineKeyQualityGate

internal object NineKeyCommitSpan {
    /**
     * 上屏 [text] 应该消耗几位数字。
     *
     * 先按词自己的读音（`readingDigits`），再退回当前整串切分，最后才整串消耗。旧的「只看切分」
     * 写法在 DP 整句/混合切分与用户点的词不一致时会算出 0 位，导致 preedit 不变、候选条保持原样。
     */
    fun consumed(
        buffer: String, text: String, digitBuffer: String, pickedReading: String?, pickedInitials: String?,
        initialsOfWord: (String) -> String?, readingDigits: (String) -> String, segmentation: () -> String?
    ): Int {
        if (buffer.isEmpty()) return 0
        val exact = NineKeyLocalCandidates.exactReadingExtra.value
        if (NineKeyExactReading.consumesWhole(buffer, pickedReading, digitBuffer,
                exact?.code, exact?.reading, exact?.words.orEmpty(), text)) return buffer.length
        // Expanded exact-initials words consume the whole short code, even if the current
        // syllable segmentation happens to describe only a prefix of that code.
        val shortHotwords = NineKeyLexicon.current()?.shortHotwords
        val rankedInitials = NineKeyLexicon.current()?.rankedInitials.orEmpty()
        val exactWords = (shortHotwords?.let { NineKeyExpandedExtras.shortInitials(it, buffer) }.orEmpty() +
            NineKeyExpandedExtras.selectedInitials(rankedInitials, buffer, pickedInitials))
        if (NineKeyExpandedExtras.consumesWholeShortRun(
                buffer, digitBuffer, text, NineKeyLocalCandidates.texts(),
                NineKeyLocalCandidates.expandedTexts(), exactWords,
            )) {
            return buffer.length
        }
        if (buffer.length in 2..NineKeyQualityGate.INITIALS_BUCKET_MAX_DIGITS &&
            NineKeyQualityGate.directInitials(text, initialsOfWord(text), buffer)) return buffer.length
        if (buffer == digitBuffer && NineKeyLexicon.current()?.full?.dailyShortWords(buffer)?.contains(text) == true)
            return buffer.length
        val digits = readingDigits(text)
        return fallback(buffer, digits, segmentation())
    }

    internal fun fallback(buffer: String, reading: String, segmentation: String?): Int {
        if (reading.isNotEmpty() && buffer.startsWith(reading)) return reading.length
        if (!segmentation.isNullOrEmpty() && buffer.startsWith(segmentation)) return segmentation.length
        return buffer.length
    }
}
