// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePool
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStore
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates

/** The focused reading, strip, segment actions and expanded rows belong to the same digit run. */
internal object NineKeyPagePublisher {
    fun pool(
        stamp: String, published: List<String>, broad: List<String>?, focused: Boolean, filtered: Boolean,
        sentences: List<String>, extra: List<String>, emoji: List<String>, formats: List<String>,
        literal: String?, chips: List<NineKeySegmentedCandidates.Chip>,
    ) = NineKeyCandidatePool(
        stamp, broad ?: published,
        sentences = when {
            focused -> emptyList()
            filtered -> sentences.filter { it in published }
            else -> sentences
        },
        otherWords = if (focused) emptyList() else extra,
        emoji = emoji, formatChips = formats, literalLabel = literal, segmentChips = chips.map { it.word },
    )

    fun publish(
        store: NineKeyCandidatePoolStore, pool: NineKeyCandidatePool, words: List<String>,
        shortcuts: List<PinyinCustomPhrase>, chips: List<NineKeySegmentedCandidates.Chip>,
        plan: NineKeySegmentedCandidates.Plan?, commit: (String) -> Unit,
    ) {
        store.store(pool)
        NineKeyLocalCandidates.setSegmentPlan(chips, plan?.sectionWords().orEmpty(),
            plan?.sections?.map { it.reading }.orEmpty())
        NineKeyLocalCandidates.updatePage(words, shortcuts, pool.otherWords, commit)
    }
}
