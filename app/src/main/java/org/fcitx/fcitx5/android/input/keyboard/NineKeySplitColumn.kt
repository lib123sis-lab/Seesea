/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLiteralLetters
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyPreviewText
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmentationPrefs
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySlotMemo
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.ninekey.NineKeyInitialsHint
import org.fcitx.fcitx5.android.input.preedit.NineKeySyllableEditor

/** Own the per-keyboard segmentation cache and the mapping between displayed and raw rows. */
internal class NineKeySplitColumn(
    private val sideColumn: NineKeySideColumn,
    private val session: NineKeySessionBuffer,
    private val readings: NineKeyCandidateReadings,
    private val hiddenWords: () -> Set<String>,
    private val bindSideReadings: (String, List<String>, Int, List<String>, String?) -> Unit,
) {
    private val context get() = sideColumn.context
    private val segmentationCountCache = HashMap<String, Int>()
    private val prefixSession = NineKeySegmenter.PrefixSession()
    private val segmentationMemo = NineKeySlotMemo<SegmentRun>(capacity = 8)
    private val emptyRun = SegmentRun(emptyList(), false)

    var segmentations: List<NineKeySegmenter.Segmentation> = emptyList()
        private set
    var mixedFallback = false
        private set
    var selected = 0
    val current get() = segmentations.getOrNull(selected)
    var displayed: List<NineKeySegmenter.Segmentation> = emptyList()
        private set

    fun clearRows() {
        segmentations = emptyList()
        displayed = emptyList()
        selected = 0
    }

    fun clearPrefix() = prefixSession.clear()
    fun invalidateCounts() = segmentationCountCache.clear()

    private class SegmentRun(val segmentations: List<NineKeySegmenter.Segmentation>, val mixed: Boolean)

    fun recall(
        buffer: String, syllables: NineKeySyllables?, restoredSplit: NineKeySegmenter.Segmentation?,
    ): NineKeySplitChoices.Recall {
        val run = segment(buffer, syllables)
        mixedFallback = run.mixed
        segmentations = run.segmentations
        if (restoredSplit != null &&
            segmentations.none { it == restoredSplit } &&
            NineKeyPreviewText.exactSegmentation(buffer, restoredSplit.preedit) != null
        ) {
            segmentations = segmentations + restoredSplit
        }
        return NineKeySplitChoices.Recall(segmentations, selected, restoredSplit)
    }

    private fun segment(buffer: String, syllables: NineKeySyllables?): SegmentRun {
        if (buffer.isEmpty() || syllables == null) return emptyRun
        return NineKeyPerf.timedMicros("publish.segment") {
            val mask = CorrectionPolicy.read(context, true).mask
            val cacheKey = "$buffer|${System.identityHashCode(syllables)}|$mask"
            segmentationMemo.get(cacheKey) { computeSegmentRun(buffer, syllables, mask) } ?: emptyRun
        }
    }

    private fun computeSegmentRun(buffer: String, syllables: NineKeySyllables, mask: Int): SegmentRun {
        // #9: DP first; if it explains the whole run keep its beams. Greedy and mixed splits
        // are only fallbacks, so a well-formed run never loses its ranked DP alternatives.
        val dp = prefixSession.segment(buffer, syllables,
            NineKeySegmenter.SegmentOptions(fuzzyMask = mask))
        if (dp.isNotEmpty()) return SegmentRun(dp, false)
        val greedy = NineKeySegmenter.segmentGreedy(buffer, syllables)
        if (greedy != null) return SegmentRun(listOf(greedy), false)
        val mixed = NineKeySegmenter.segmentMixed(buffer, syllables)
        return SegmentRun(mixed, mixed.isNotEmpty())
    }

    /** L2: 1–9 → exact count, ≥10 → 9+ (badge only needs this tier). */
    fun countCandidatesForInitials(initials: String): Int {
        if (initials.isEmpty()) return 0
        val code = NineKeyCandidateRules.encodeDigits(initials)
        if (code.isEmpty()) return 0
        val lexicon = NineKeyLexicon.current() ?: return 0
        return segmentationCountCache.getOrPut(code) {
            val sink = ArrayList<String>(32)
            var count = lexicon.index.appendWords(code, sink, 32)
            if (count < 32) count += lexicon.full.appendPrefix(code, sink, null, 32 - count)
            if (count < 32) count += lexicon.phrases.appendWords(code, sink, 32 - count)
            count
        }
    }

    private fun longestCandidateCode(candidates: List<String>): Int {
        var longest = session.digits.length
        for (i in 0 until minOf(12, candidates.size)) {
            val reading = readings.readingOf(candidates[i]).orEmpty()
            if (reading.isNotEmpty()) {
                longest = maxOf(longest, NineKeyCandidateRules.encodeDigits(reading).length)
            }
        }
        return longest
    }

    fun render(page: NineKeyPageComposer, ranked: NineKeyPageRanking.RankedPage) {
        val recall = page.recall
        val preedit = page.preedit
        val hints = page.hints
        val spelling = page.spelling
        val pickedInitials = page.pickedInitials
        val pickedReading = page.pickedReading
        val pickedSegmentation = page.pickedSegmentation
        val buffer = recall.buffer
        // Correct the hint after final ranking without changing native commit spans.
        val compact = if ((spelling.selectedKey == null || hints.selectedMixed.isNotEmpty()) && preedit.overrideText == null && pickedSegmentation == null &&
            spelling.shortcuts.isEmpty() && buffer.length >= 2) {
            ranked.orderedPublished.firstOrNull()?.let { word ->
                ranked.peerReading ?: ranked.carried?.takeIf { it.word == word }?.spelling ?: recall.commonIndex.previewSpelling(word, buffer)
            }
        } else null
        NineKeyLocalCandidates.setSegmentationPreview(
            compact ?: preedit.preview?.takeIf { it == preedit.directory || it == preedit.firstCandidateReading }
        )
        NineKeyLocalCandidates.setPreedit(compact ?: preedit.preview)
        // A full reading verified against this run can lead the column even after beam pruning.
        val automaticSplit = NineKeyPreviewText.exactSegmentation(buffer, ranked.peerReading ?: preedit.firstCandidateReading)?.let { exact ->
            segmentations.firstOrNull { it.syllables == exact.syllables } ?: exact.also {
                segmentations = segmentations + it
            }
        }
        val activeSplit = recall.pickedSeg ?: automaticSplit

        val leading = ranked.orderedPublished.firstOrNull()
        val initialsMode = recall.pickedSeg == null && pickedReading == null
        val continuation = hints.continuationHint
        val repeated = if (segmentations.isEmpty()) null else NineKeyLiteralLetters.repeatedRun(buffer)
        val previous = selected.takeIf { it <= segmentations.lastIndex } ?: 0
        displayed = emptyList()
        selected = 0
        when {
            initialsMode && pickedInitials != null && session.initialChoices.any { it.initials == pickedInitials } ->
                sideColumn.showInitialsHints(session.initialChoices, selectedInitials = pickedInitials)
            initialsMode && continuation != null && session.continuation?.word in ranked.orderedPublished &&
                (pickedInitials == null || pickedInitials == continuation) -> {
                val initials = linkedSetOf(continuation)
                for (i in 0 until minOf(12, ranked.orderedPublished.size)) {
                    recall.commonIndex.initialsOf(ranked.orderedPublished[i], buffer)?.let(initials::add)
                    if (initials.size == 3) break
                }
                sideColumn.showInitialsHints(initials.map(::hint), currentSentence = leading)
            }
            buffer.length == 1 -> sideColumn.showLetters(buffer[0])
            segmentations.isEmpty() -> if (buffer.isEmpty()) sideColumn.showIdle() else showVerifiedHints(recall, leading)
            repeated != null && repeated.length >= 3 -> sideColumn.showInitialsHints(
                listOf(NineKeySideSegmentation(repeated, 0, repeated, countCandidatesForInitials(repeated))),
                currentSentence = recall.finalCandidates.firstOrNull(),
            )
            mixedFallback && activeSplit == null -> {
                selected = previous
                val literal = NineKeyLiteralLetters.lettersFor(buffer)
                val reading = mixedLetters(segmentations)?.takeIf { it.isNotBlank() }
                val rows = NineKeyInitialsHint.mixedRows(buffer, literal, reading, hints.initialsHints).map(::hint)
                val sentence = recall.finalCandidates.firstOrNull()
                if (rows.any { NineKeySideColumnPolicy.accepts(it.text, sentence) }) {
                    sideColumn.showInitialsHints(rows, currentSentence = sentence)
                } else showVerifiedHints(recall, leading)
            }
            else -> {
                selected = previous
                showSplitRows(recall, preedit, activeSplit, pickedSegmentation == null)
            }
        }
    }

    private fun hint(text: String) = NineKeySideSegmentation(text, 0, text, 0)

    private fun showVerifiedHints(recall: NineKeyRecall, leading: String?) {
        val rows = recall.commonIndex.sideHints(recall.buffer, hiddenWords()).values.distinct().take(3).map(::hint)
        if (rows.isEmpty()) sideColumn.showEmpty()
        else sideColumn.showInitialsHints(rows, currentSentence = leading)
    }

    private fun showSplitRows(
        recall: NineKeyRecall,
        preedit: NineKeyPreedit,
        activeSplit: NineKeySegmenter.Segmentation?,
        automatic: Boolean,
    ) {
        val buffer = recall.buffer
        // All rows share the same digit run. Resolve its saved lock just once.
        val locked = NineKeySegmentationPrefs.initialsFor(context, buffer)
        if (automatic && locked != null) {
            val lockedIndex = segmentations.indexOfFirst { it.initials == locked }
            if (lockedIndex >= 0) selected = lockedIndex
        }
        val selectedSeg = activeSplit ?: segmentations.getOrNull(selected)
        val sideRows = NineKeyPerf.timedMicros("publish.side") {
            NineKeySplitChoices.Column(segmentations, activeSplit, preedit.preferredSyllable).rows(
                buffer.length, selectedSeg, ::countCandidatesForInitials
            ) { initials -> initials.isNotEmpty() && initials == locked }
        }
        displayed = sideRows.map { segmentations[it.rawIndex] }
        val previewPreedit = preedit.preview?.takeIf {
            it.all { ch -> ch in 'a'..'z' || ch == ' ' } && NineKeyCandidateRules.encodeDigits(it) == buffer
        } ?: selectedSeg?.preedit?.trimEnd() ?: NineKeyLocalCandidates.preview().orEmpty()
        val parts = previewPreedit.trim().split(' ').filter(String::isNotEmpty)
        NineKeySyllableEditor.clampTo(parts.size)
        val targetIndex = NineKeySyllableEditor.activeIndex.takeIf { it in parts.indices } ?: parts.lastIndex
        val targetCode = syllableCode(parts, targetIndex, buffer)
        val syllableCandidates = NineKeyLastSyllableCandidates.forDigits(targetCode)
        if (syllableCandidates.isNotEmpty()) {
            bindSideReadings(buffer, parts, targetIndex, syllableCandidates, parts.getOrNull(targetIndex))
        } else if (sideRows.isNotEmpty() && sideRows.all { it.candidateCount <= 0 }) {
            sideColumn.showInitialsHints(
                sideRows,
                currentSentence = recall.finalCandidates.firstOrNull(),
                selectableSegmentations = true,
            )
        } else {
            sideColumn.showSegmentations(
                sideRows,
                0,
                buffer.length,
                longestCandidateCode(recall.finalCandidates),
                literalHint = NineKeyLiteralLetters.lettersFor(buffer),
            )
        }
    }

    /** Only the edited syllable (otherwise the last) needs a digit slice. */
    private fun syllableCode(parts: List<String>, index: Int, digits: String): String {
        if (index !in parts.indices) return ""
        var offset = 0
        for (i in 0 until index) offset += parts[i].length
        val end = offset + parts[index].length
        return if (end <= digits.length) digits.substring(offset, end) else ""
    }
}
