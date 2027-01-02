/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.HotwordCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyChoicePolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyEmoji
import org.fcitx.fcitx5.android.input.candidates.NineKeyFormatCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyPreviewText
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeyShorthand
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.candidates.NineKeyWholeWord
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.input.ninekey.NineKeyInitialsHint

internal const val LITERAL_CANDIDATE_PREFIX = "原样上屏："

internal fun fallbackInitials(buffer: String): String {
    val syllables = NineKeySyllables.current() ?: return ""
    return NineKeyShorthand.initials(buffer, syllables)
}

internal fun mixedLetters(source: List<NineKeySegmenter.Segmentation>): String? =
    source.firstOrNull()?.syllables?.joinToString("")?.takeIf { it.isNotEmpty() }

internal fun literalCandidate(buffer: String, segmentations: List<NineKeySegmenter.Segmentation>): String =
    mixedLetters(segmentations)?.replace(" ", "")?.takeIf { it.isNotEmpty() }
        ?: fallbackInitials(buffer).replace(" ", "").ifEmpty { buffer }

/** One synchronous pass. Keep the same selection, hidden words and commit spans through every merge. */
internal class NineKeyPageComposer(
    private val host: NineKeyPageRanking.Host,
    private val sideColumn: NineKeySideColumn,
    private val plans: NineKeySentencePlans,
    private val readings: NineKeyCandidateReadings,
    formatCommit: MutableMap<String, String>,
    val recall: NineKeyRecall,
    private val segmentations: List<NineKeySegmenter.Segmentation>,
    private val mixedFallback: Boolean,
    val pickedInitials: String?,
    val pickedReading: String?,
    val pickedSegmentation: NineKeySegmenter.Segmentation?,
    private val selectedLetter: Char?,
    private val localSyllableOverride: List<String>?,
    private val lastCommittedWord: String?,
    private val contextScoringOn: Boolean,
) {
    private val context get() = sideColumn.context
    private val session get() = host.session
    private val buffer = recall.buffer
    private val hidden = host.hiddenWords()
    private val selection = pickedReading ?: pickedInitials ?: recall.pickedSeg?.syllables?.joinToString("")

    val hints = prepareHints(formatCommit)
    val words = mergeSentences()
    val strip = mergeSegments()
    val spelling = applySpellings()
    val preedit = choosePreedit()

    private fun fullHint(buffer: String): String? {
        val lexicon = NineKeyLexicon.current() ?: return null
        val words = ArrayList<String>(1)
        val pinyins = ArrayList<String>(1)
        lexicon.full.appendPrefix(buffer, words, pinyins, 1)
        val pinyin = pinyins.firstOrNull() ?: return null
        return lexicon.full.partialHint(buffer, pinyin).takeIf { it.isNotEmpty() }
    }

    private fun prepareHints(formatCommit: MutableMap<String, String>): NineKeyHints {
        // T9 codes are phonetic input. Never group a long spelling as a currency amount.
        val formatCandidates = NineKeyFormatCandidates.candidates(buffer, literalDigits = false)
        formatCommit.clear()
        formatCandidates.forEach { (label, action) ->
            formatCommit[label] =
                if (action == NineKeyFormatCandidates.Actions.PHONE) buffer else label
        }
        // 任务 3：多个字母无法识别时，把用户按下的字母串本身作为最后一个候选兜底。
        val continuationHint = session.continuation?.takeIf { buffer == session.digits && it.word !in hidden }
            ?.spelling?.replace(" ", "")?.takeIf { it.length == buffer.length && it.length <= 4 }
        val selectedMixed = if (pickedInitials != null && recall.pickedSeg == null && pickedReading == null &&
            (segmentations.isEmpty() || mixedFallback || pickedInitials == continuationHint)) {
            if (buffer.length <= 4) {
                val matches = recall.commonIndex.initialSelection(buffer, pickedInitials, hidden)
                val carry = session.continuation?.word?.takeIf { pickedInitials == continuationHint }
                if (carry == null) matches else listOf(carry) + matches.filterNot { it == carry }
            } else recall.commonIndex.sideHints(buffer, hidden).filterValues { it == pickedInitials }.keys.toList()
        } else emptyList()
        val literalText = if (recall.finalCandidates.isEmpty() && selectedMixed.isEmpty() && buffer.length >= 2) {
            literalCandidate(buffer, segmentations)
        } else {
            null
        }
        val literalLabel = literalText?.let { "$LITERAL_CANDIDATE_PREFIX$it" }
        val initialsHints = if (recall.finalCandidates.isEmpty()) {
            emptyList()
        } else {
            NineKeyInitialsHint.forRun(recall.finalCandidates, buffer, recall.pinyinLookup)
        }
        val singleDigitPreedit = if (buffer.length == 1) {
            selectedLetter?.toString()
                ?: NineKeySideColumn.KEY_LETTERS[buffer[0]]?.firstOrNull()?.toString()
        } else null
        val incompletePreedit = if (buffer.length >= 4 && segmentations.isEmpty()) {
            fullHint(buffer)
        } else null
        return NineKeyHints(
            formatCandidates, continuationHint, selectedMixed, literalText, literalLabel, initialsHints,
            singleDigitPreedit, incompletePreedit,
        )
    }

    private fun mergeSentences(): NineKeySentenceWords {
        // Emoji shorthand (75/sk → 🤔) goes to the tail only; Chinese candidates always stay first.
        val emoji = ArrayList<String>(2)
        val suggestEmoji = HiddenCandidates.suggestEmoji
        if (suggestEmoji && recall.finalCandidates.isNotEmpty()) {
            NineKeyEmoji.current()?.append(buffer, emoji, 2)
        }
        // D2: a split picked in the left column narrows the strip to its own words; the other
        // splits stay reachable from the expanded page instead of disappearing.
        val splitPrefix = pickedSegmentation?.initials.orEmpty()
        val splitWords = if (splitPrefix.isNotEmpty()) {
            recall.finalCandidates.filter { it in recall.selectedReadings || readings.initialsOfWord(it).orEmpty().startsWith(splitPrefix) }
        } else {
            recall.finalCandidates
        }
        val baseWords = if (splitWords.isEmpty()) recall.finalCandidates else splitWords
        // 二.8: whole-sentence DP covers lead the strip (at most three), per-word words follow.
        val dpSentences = NineKeyPerf.timedMicros("publish.dpSync") {
            plans.dpSentenceCandidates(buffer).filter { it !in hidden && recall.acceptsReading(it) }
        }
        val frequentExact = recall.commonIndex.exactWords(buffer)
        // A learned winner or an attested full spelling is a whole-code result, not a
        // segment. Keep it through both merges even if a late sentence worker republishes.
        val learnedLeader = if (frequentExact.isEmpty() || recall.pickedSeg != null || recall.explicitFilter != null) null
            else runCatching { UserCandidateRanker.get(context).repeatedSelection(buffer, baseWords) }.getOrNull()
                ?.takeUnless { learned ->
                    recall.syllables.entries(buffer).isEmpty() &&
                        NineKeyWholeWord.prefixOnly(learned, frequentExact)
                }
        val joined = NineKeyWholeWord.merge(learnedLeader, dpSentences, baseWords)
        val prioritized = if (learnedLeader == null) NineKeyWholeWord.promote(joined, frequentExact) else joined
        val visibleWords = if (prioritized.size > NineKeyResultLimits.TierQuotas.TOTAL_MAX) {
            prioritized.take(NineKeyResultLimits.TierQuotas.TOTAL_MAX)
        } else prioritized
        // Ambiguous digit pairs keep the emoji at the tail. Only an explicit
        // choice of initials can claim the old second-slot shortcut.
        val emojiIndex = if (suggestEmoji) NineKeyEmoji.current() else null
        val explicitEmoji = pickedInitials != null && pickedInitials == NineKeyEmoji.literalLetters(buffer)
        val automatic = recall.pickedSeg == null && pickedReading == null && pickedInitials == null
        val dailyChoices = if (automatic) {
            NineKeyLexicon.current()?.full?.surfaceDailyChoice(buffer, visibleWords) ?: visibleWords
        } else visibleWords
        if (suggestEmoji && automatic) {
            NineKeyChoicePolicy.semanticEmoji(buffer)?.let { if (it !in emoji) emoji.add(0, it) }
        }
        val displayWords = if (explicitEmoji) emojiIndex?.pinSecondSlot(dailyChoices, buffer) ?: dailyChoices
            else dailyChoices
        if (explicitEmoji) emojiIndex?.shortAbbreviationEmoji(buffer)?.let { emoji.remove(it) }
        val otherWords = if (visibleWords === recall.finalCandidates) {
            emptyList()
        } else {
            // 卡顿整改：visibleWords 是 List，`in` 是线性查找，候选多时这一步是 O(n²)。
            val visibleSet = visibleWords.toHashSet()
            recall.finalCandidates.filterNot { it in visibleSet }
        }
        return NineKeySentenceWords(
            emoji, baseWords, dpSentences, frequentExact, learnedLeader, visibleWords, displayWords, otherWords,
        )
    }

    private fun mergeSegments(): NineKeyStrip {
        sideColumn.setActiveWord(
            NineKeySideColumnPolicy.activeWord(
                words.visibleWords.firstOrNull(),
                wholeSentence = words.dpSentences.firstOrNull(),
            )
        )
        val formatChips = if (hints.formatCandidates.isEmpty()) emptyList() else hints.formatCandidates.map { it.first }
        val published = appendExtras(words.displayWords, words.emoji, hints.literalLabel, formatChips)
        NineKeyLocalCandidates.setLiteralFallback(hints.literalText, hints.literalLabel)
        NineKeyLocalCandidates.setPlaceholder(buffer.takeIf {
            words.visibleWords.isEmpty() && it.isNotEmpty() && hints.literalLabel == null
        })
        val previousLeader = if (NineKeyLocalCandidates.code() == buffer) {
            NineKeyLocalCandidates.texts().firstOrNull()
        } else null
        NineKeyLocalCandidates.setCode(buffer, localSyllableOverride?.joinToString("") ?: selection)
        // Keep the exact span of every segment, including a merged pair of adjacent segments.
        val cachedPlan = if (recall.pickedSeg == null && recall.explicitFilter != null) null else plans.segmentedPlan(buffer)
        val plan = if (recall.pickedSeg == null) cachedPlan else cachedPlan?.restrictTo(recall.pickedSeg.syllables, recall.fullReading)
        val segmentChips = plan?.chips().orEmpty()
        val segmentWords = if (segmentChips.isEmpty()) emptyList() else segmentChips.map { it.word }
        val mergeChips = NineKeyPerf.timedMicros("local.merge") {
            if (plan == null || plan.sections.size < NineKeyMergeChips.WINDOW) emptyList()
            else NineKeyMergeChips.build(plan, buffer, segmentWords + published)
        }
        val publishedWithMerge = NineKeyMergeChips.insert(published, formatChips.size, mergeChips)
        val combinedSegments = if (mergeChips.isEmpty()) segmentChips else segmentChips + mergeChips
        val wholeLeader = words.displayWords.firstOrNull()?.takeIf { word ->
            word == words.learnedLeader || word in words.frequentExact ||
                (segmentWords.isNotEmpty() && word.length > 1 && word in words.baseWords &&
                    readings.fullPinyinOf(word)?.let { NineKeyCandidateRules.encodeDigits(it) } == buffer)
        }
        val stripWords = NineKeyWholeWord.merge(wholeLeader, segmentWords, publishedWithMerge)
        return NineKeyStrip(
            formatChips, previousLeader, plan, combinedSegments, wholeLeader, stripWords,
        )
    }

    private fun applySpellings(): NineKeySpellings {
        val selectedKey = selection ?: selectedLetter?.toString()?.takeIf { buffer.length == 1 }
        val shortcuts = UserShortcutIndex.current
            .matches(buffer, hidden, selectedKey)
        val unpersonalized = if (selectedKey == null && pickedSegmentation == null && localSyllableOverride == null) {
            recall.commonIndex.lookup(buffer, CorrectionPolicy.read(context, true))
                .withInitial(recall.commonIndex.externalInitial(buffer, readings.lookup))
                .withInitial(recall.commonIndex.appInitial(buffer,
                    HotwordCandidates.prominentApps()))
                .excluding(hidden).inContext(lastCommittedWord)
        } else if (hints.selectedMixed.isNotEmpty()) {
            CommonReadings.NONE.copy(abbreviated = hints.selectedMixed)
        } else CommonReadings.NONE
        val personal = shortcuts.isEmpty() && unpersonalized.words.isNotEmpty() &&
            host.currentLearningSession() != null
        val learnedShortcuts = if (personal && buffer.length in 2..8) {
            UserCandidateRanker.get(context).learnedInitials(buffer, recall.commonIndex.initialWords(buffer), hidden)
        } else emptyList()
        val familiar = if (unpersonalized.exact.isEmpty()) learnedShortcuts.take(3) else emptyList()
        val common = NineKeySpellingMerge.withFamiliarInitials(unpersonalized, familiar)
        val mergedWords = NineKeySpellingMerge.merge(
            buffer, strip.stripWords, common, words.learnedLeader, strip.wholeLeader, recall.fullReading
        )
        val syllableEntries = recall.syllables.entries(buffer)
        val contextWinner = if (personal && contextScoringOn) {
            NineKeyChoicePolicy.contextWord(lastCommittedWord, common.exact.ifEmpty { common.abbreviated }) { prev, word ->
                org.fcitx.fcitx5.android.data.lm.LmCache.cache.bonus(prev, word)
            }
        } else null
        val timeHint = if (contextWinner == null && words.learnedLeader == null && familiar.isEmpty() &&
            selectedKey == null && pickedSegmentation == null && localSyllableOverride == null
        ) NineKeyChoicePolicy.greeting(common.exact) {
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        } else null
        val initialLeader = if (shortcuts.isEmpty() && words.learnedLeader == null && common.words.isNotEmpty()) {
            NineKeyChoicePolicy.choose(buffer, mergedWords.firstOrNull(), common, contextWinner ?: timeHint,
                familiar.firstOrNull(), syllableEntries.isNotEmpty())
        } else null
        val combinedWords = if (initialLeader != null && initialLeader != mergedWords.firstOrNull()) {
            listOf(initialLeader) + mergedWords.filterNot { it == initialLeader }
        } else mergedWords
        val preliminary = UserShortcutIndex.insert(
            PinnedCandidates.order(context, buffer, combinedWords), shortcuts
        )
        val shortcutWords = shortcuts.mapTo(hashSetOf()) { it.value }.apply { addAll(common.words) }
        return NineKeySpellings(
            selectedKey, shortcuts, learnedShortcuts, common, syllableEntries, initialLeader, combinedWords,
            preliminary, shortcutWords,
        )
    }

    private fun choosePreedit(): NineKeyPreedit {
        val preferredSyllable = recall.finalCandidates.firstOrNull()?.let(readings::readingOf)
        val directory = (pickedSegmentation
            ?: segmentations.firstOrNull { it.syllables.firstOrNull() == preferredSyllable }
            ?: recall.splitRecall.fallback)?.preedit
        val lockedReading = spelling.selectedKey != null || pickedSegmentation != null || localSyllableOverride != null ||
            words.learnedLeader != null || spelling.shortcuts.isNotEmpty() ||
            (spelling.readings.isNotEmpty() && PinnedCandidates.words(context, buffer).isNotEmpty())
        val dominant = spelling.readings.firstOrNull()?.takeIf {
            !lockedReading && spelling.common.exact.isEmpty() && buffer.length >= 2 &&
                spelling.preliminary.firstOrNull()?.length != 1 && it.frequency >= 80
        }?.syllable
        val fullSyllable = dominant ?: NineKeyPreviewText.fullSyllable(
            buffer, spelling.readings.singleOrNull()?.syllable,
            lockedReading || (buffer.length == 4 && spelling.common.exact.isNotEmpty())
        )
        val firstCandidateReading = fullSyllable ?: if (pickedSegmentation == null && pickedInitials == null) {
            spelling.preliminary.firstOrNull()?.let { recall.commonIndex.readingOf(it, buffer) ?: readings.segmentReading(it) }
        } else {
            null
        }
        val verifiedInitials = if (!lockedReading && fullSyllable == null && buffer.length >= 4 &&
            spelling.common.exact.isEmpty() && spelling.preliminary.firstOrNull()?.length == buffer.length) {
            recall.commonIndex.initialsOf(spelling.preliminary.first(), buffer)
        } else null
        val computedPreview = verifiedInitials ?: NineKeyPreviewText.choose(
            digits = buffer,
            directory = directory,
            incompleteHint = hints.incompletePreedit,
            singleKeyHint = hints.singleDigitPreedit,
            initials = fallbackInitials(buffer).replace(" ", "").ifEmpty { null },
            firstCandidateReading = firstCandidateReading,
        )
        // r11 ②：本地重建的替换音节优先；长度和当前 digit 串对不上就作废，
        // 避免把上一次替换的旧串带到新输入里。
        val overrideText = localSyllableOverride?.joinToString(" ")
            ?.takeIf { it.replace(" ", "").length == buffer.length }
        val preview = overrideText ?: computedPreview
        return NineKeyPreedit(
            preferredSyllable, directory, lockedReading, firstCandidateReading, overrideText, preview,
        )
    }

    private fun appendExtras(
        words: List<String>, emoji: List<String>, literal: String?, formats: List<String>,
    ): List<String> {
        if (emoji.isEmpty() && literal == null && formats.isEmpty()) return words
        return buildList(words.size + emoji.size + formats.size + 1) {
            addAll(words)
            addAll(emoji)
            if (literal != null) add(literal)
            addAll(formats)
        }
    }
}
