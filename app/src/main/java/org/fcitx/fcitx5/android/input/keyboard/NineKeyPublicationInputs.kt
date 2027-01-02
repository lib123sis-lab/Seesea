/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates

/** One pass keeps the original candidate lists, commit spans and reading snapshot together. */
internal class NineKeyRecall(
    val buffer: String,
    val syllables: NineKeySyllables,
    val splitRecall: NineKeySplitChoices.Recall,
    val pickedSeg: NineKeySegmenter.Segmentation?,
    val lexicon: NineKeyLexicon.Snapshot?,
    val pinyinLookup: (String) -> String?,
    val explicitFilter: String?,
    val selectedReadings: Map<String, String>,
    val commonIndex: CommonReadings,
    val fullReading: (String) -> String?,
    val acceptsReading: (String) -> Boolean,
    val finalCandidates: List<String>,
)

internal class NineKeyHints(
    val formatCandidates: List<Pair<String, String>>,
    val continuationHint: String?,
    val selectedMixed: List<String>,
    val literalText: String?,
    val literalLabel: String?,
    val initialsHints: List<String>,
    val singleDigitPreedit: String?,
    val incompletePreedit: String?,
)

internal class NineKeySentenceWords(
    val emoji: List<String>,
    val baseWords: List<String>,
    val dpSentences: List<String>,
    val frequentExact: List<String>,
    val learnedLeader: String?,
    val visibleWords: List<String>,
    val displayWords: List<String>,
    val otherWords: List<String>,
)

internal class NineKeyStrip(
    val formatChips: List<String>,
    val previousLeader: String?,
    val plan: NineKeySegmentedCandidates.Plan?,
    val combinedSegments: List<NineKeySegmentedCandidates.Chip>,
    val wholeLeader: String?,
    val stripWords: List<String>,
)

internal class NineKeySpellings(
    val selectedKey: String?,
    val shortcuts: List<PinyinCustomPhrase>,
    val learnedShortcuts: List<String>,
    val common: CommonReadings.Matches,
    val readings: List<NineKeySyllables.Entry>,
    val initialLeader: String?,
    val combinedWords: List<String>,
    val preliminary: List<String>,
    val shortcutWords: MutableSet<String>,
)

internal class NineKeyPreedit(
    val preferredSyllable: String?,
    val directory: String?,
    val lockedReading: Boolean,
    val firstCandidateReading: String?,
    val overrideText: String?,
    val preview: String?,
)
