/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePool
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyExactReading
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmentationPrefs
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import timber.log.Timber

/** Handle left-column choices, delayed exact readings and edits of the highlighted syllable. */
internal class NineKeySentenceSplits(
    private val keyboard: NineKeySentenceKeyboard,
    private val session: NineKeySessionBuffer,
    private val column: NineKeySplitColumn,
    private val readings: NineKeyCandidateReadings,
) {
    private val context get() = keyboard.context
    private val digitBuffer get() = session.digits

    private val sideColumn get() = keyboard.sideColumn
    private val candidates get() = keyboard.candidates
    private var exactReadingEpoch = 0L

    fun cancelExactReading() {
        exactReadingEpoch++
    }

    fun bind() {
        sideColumn.onSegmentationSwipe = { delta -> swipeSegmentation(delta) }
        sideColumn.onSegmentationLocked = { row -> lockSegmentation(row) }
        sideColumn.onInitialsSelected = { initials ->
            // m02501 C: a tap must change the *filter*, not only the highlight. The column can
            // hand back a stale value from the previous run; NineKeyInitialsFilter rejects it.
            val filter = NineKeyInitialsFilter.apply(digitBuffer, initials)
            if (filter.isNotEmpty()) {
                // Tap the highlighted hint again to restore the complete digit bucket.
                val release = session.pickedInitials == filter && session.initialChoices.any { it.initials == filter }
                session.initialChoices = if (release) emptyList() else sideColumn.visibleInitials
                session.pickedInitials = if (release) null else filter
                session.pickedReading = null
                keyboard.publishLocalCandidates()
            }
        }
        sideColumn.onSegmentationInitials = { initials ->
            session.pickedInitials = NineKeyInitialsFilter.apply(digitBuffer, initials).takeIf { it.isNotEmpty() }
            session.pickedReading = null
        }
        sideColumn.onSegmentationCount = { row -> column.countCandidatesForInitials(row.initials) }
    }

    fun selectSegmentation(index: Int) {
        if (column.segmentations.isEmpty()) return
        // The 「更多」 panel can hand back an index computed against a segment list that was
        // rebuilt while the popup was open; keep the whole path defensive so a stale tap
        // degrades to "no change" instead of taking the IME process down.
        runCatching { applySegmentation(index) }.onFailure { t ->
            Timber.e(t, "nine-key split select failed index=%d segments=%d", index, column.segmentations.size)
            runCatching {
                DebugBus.record(
                    "ninekey.split",
                    "select index=$index segments=${column.segmentations.size} ${t::class.java.simpleName}: ${t.message}",
                )
            }
        }
    }

    private fun applySegmentation(index: Int) {
        if (column.segmentations.isEmpty()) return
        val chosen = column.displayed.getOrNull(index)
        val raw = chosen?.let { row ->
            column.segmentations.indexOfFirst { it == row }.takeIf { it >= 0 }
        } ?: index
        column.selected = raw.coerceIn(0, column.segmentations.lastIndex)
        session.pickedSegmentation = column.current
        // #2: filter the candidate page with this split's own initials, not the display string.
        session.pickedInitials = NineKeyInitialsFilter.apply(digitBuffer, chosen?.initials.orEmpty())
            .takeIf { it.isNotEmpty() }
        // m02501 C: remember the split's full reading so `gan ba` and `gao ba` stay distinct.
        session.pickedReading = chosen?.preedit?.replace(" ", "")?.lowercase()?.takeIf { it.isNotEmpty() }
        scheduleExactReading(chosen?.syllables?.size ?: 0)
        // Optimistic switch: reorder the chips already on screen, then let the full publish
        // (which may re-rank for the split) replace them on the next frame.
        session.pickedSegmentation?.let { chosen ->
            val split = chosen.preedit.replace(" ", "")
            val current = NineKeyLocalCandidates.texts()
            val (matching, others) = current.partition {
                readings.readingOf(it)?.replace(" ", "")?.startsWith(split) == true
            }
            if (matching.isNotEmpty()) {
                NineKeyLocalCandidates.reorderTo(matching + others)
            }
        }
        keyboard.post {
            // B：点选一行切分 = 新的输入指纹。旧候选池与取词缓存都不可信，必须先作废再重算，
            // 否则 `gan ba` 之后条上仍是点之前那一池（只靠过滤旧池是不够的）。
            candidates.invalidateSelection()
            if (keyboard.isAttachedToWindow) keyboard.publishLocalCandidates()
        }
    }

    private fun scheduleExactReading(syllableCount: Int) {
        val epoch = ++exactReadingEpoch
        NineKeyLocalCandidates.clearExactReadingExtra()
        val code = digitBuffer
        val reading = session.pickedReading
        val eligible = NineKeyExactReading.eligible(code, reading, syllableCount, NineKeyCandidateRules::encodeDigits)
        if (!eligible) return
        val service = keyboard.imeService() ?: return
        val connection = service.currentInputConnection ?: return
        val request = NineKeyExactReading.Request(epoch, service.inputSessionId, connection,
            service.directEditGeneration, code, requireNotNull(reading))
        candidates.expandedRecall.lookupExact {
            val result = runCatching {
                if (SingleSyllableChars.hasReading(request.reading))
                    SingleSyllableChars.charsOf(request.reading, NineKeyExactReading.LIMIT)
                else emptyList()
            }.getOrDefault(emptyList())
            keyboard.mainHandler.post {
                val current = NineKeyExactReading.current(request, exactReadingEpoch, service.inputSessionId,
                    service.currentInputConnection, service.directEditGeneration, digitBuffer, session.pickedReading)
                val codeCurrent = NineKeyLocalCandidates.code() == request.code
                val nineKey = org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()
                if (current && codeCurrent && nineKey) {
                    NineKeyLocalCandidates.setExactReadingExtra(request.code, request.reading, result)
                    if (keyboard.isAttachedToWindow && result.isNotEmpty()) {
                        candidates.lastPublishSignature = null
                        keyboard.publishLocalCandidates()
                    }
                }
            }
        }
    }

    /** B: vertical swipe on the column asks for the adjacent displayed split. */
    private fun swipeSegmentation(delta: Int) {
        val shown = column.displayed
        if (shown.size <= 1) return
        val current = shown.indexOfFirst { it == column.current }
        val target = (current + delta).coerceIn(0, shown.lastIndex)
        if (target == current) return
        selectSegmentation(target)
    }

    /** A: persist the lock for this digit run; tapping a locked split again removes it. */
    private fun lockSegmentation(row: NineKeySideSegmentation) {
        if (row.initials.isEmpty() || digitBuffer.isEmpty()) return
        val locked = NineKeySegmentationPrefs.isLocked(context, digitBuffer, row.initials)
        if (locked) {
            NineKeySegmentationPrefs.unlock(context, digitBuffer)
        } else {
            NineKeySegmentationPrefs.lock(context, digitBuffer, row.initials)
        }
        column.selected = row.rawIndex.coerceIn(0, column.segmentations.lastIndex)
        session.pickedSegmentation = column.current
        // B：锁定/解锁切分同样换了一档输入，旧池整池作废后再重算。
        candidates.invalidateSelection()
        keyboard.publishLocalCandidates()
    }

    fun bindSideReadings(
        buffer: String, parts: List<String>, index: Int, options: List<String>, selected: String?,
    ) {
        val editor = keyboard.imeService()?.inputSessionId
        sideColumn.showSyllableCandidates(options, selected) { picked ->
            if (editor == null || keyboard.imeService()?.inputSessionId != editor ||
                session.digits != buffer || index !in parts.indices) return@showSyllableCandidates
            val choice = NineKeySideReading(buffer, parts, index, picked)
            val original = parts[index]
            if ((picked.length < original.length || (session.sideReading?.remaining?.isNotEmpty() == true && choice.remaining.isNotEmpty())) &&
                choice.validFor(buffer)) {
                session.sideReading = choice
                session.pickedReading = choice.syllables.joinToString("")
                session.pickedSegmentation = null
                session.pickedInitials = null
                session.localSyllableOverride = null
                scheduleExactReading(choice.syllables.size)
                keyboard.publishLocalCandidates(forceSideColumn = true)
            } else {
                if (!t9Digits(picked).startsWith(t9Digits(original))) return@showSyllableCandidates
                session.sideReading = null
                if (!localRebuildSyllable(index, picked, parts.joinToString(" "))) return@showSyllableCandidates
            }
        }
    }

    /** Resolve a shorter syllable against only the digits it actually covers. */
    fun publishSideReading(selection: NineKeySideReading): Boolean {
        val buffer = selection.digits
        val code = selection.consumed
        val hidden = keyboard.hiddenWords()
        val common = CommonReadings.current
        val words = NineKeySideWords.resolve(selection, common)
        words.removeAll(hidden)
        val shortcuts = UserShortcutIndex.current
            .matches(code, hidden, selection.syllables.joinToString(""))
        val items = UserShortcutIndex.insert(words.toList(), shortcuts)
        if (items.isEmpty()) return false
        val completions = if (selection.remaining.isEmpty()) emptyList() else {
            val rows = common.exactWords(buffer).mapNotNull { word ->
                common.readingOf(word, buffer)?.let { word to it }
            } + NineKeyLexicon.current()?.full?.exactEntries(buffer).orEmpty()
            selection.completions(rows, hidden)
        }
        val combined = completions + items.filterNot { it in completions }
        val chips = combined.map {
            if (it in completions) NineKeySegmentedCandidates.Chip(it, 0, buffer, "")
            else NineKeySegmentedCandidates.Chip(it, 0, code, selection.remaining)
        }
        candidates.expandedRecall.cancel()
        candidates.formatCommit.clear()
        NineKeyLocalCandidates.setLiteralFallback(null, null)
        NineKeyLocalCandidates.setPlaceholder(null)
        NineKeyLocalCandidates.setCode(buffer, selection.preview)
        NineKeyLocalCandidates.setExpandedExtra(emptyList())
        NineKeyLocalCandidates.setSegmentationPreview(null)
        NineKeyLocalCandidates.setSegmentPlan(chips, emptyList())
        NineKeyLocalCandidates.setPreedit(selection.preview)
        candidates.candidatePool.store(NineKeyCandidatePool(keyboard.stamp(), combined, segmentChips = combined))
        NineKeyLocalCandidates.update(combined, shortcuts) { keyboard.commits.commitLocalCandidate(buffer, it) }
        val suffix = selection.remaining
        val suffixOptions = NineKeyLastSyllableCandidates.forDigits(suffix)
        val next = suffixOptions.firstOrNull { t9Digits(it) == suffix }
        if (next != null) {
            // Keep the locked prefix while choosing the next syllable.
            val parts = selection.syllables + next
            bindSideReadings(buffer, parts, parts.lastIndex, suffixOptions, null)
        } else {
            val options = NineKeyLastSyllableCandidates.forDigits(t9Digits(selection.parts[selection.index]))
            bindSideReadings(buffer, selection.parts, selection.index, options, selection.choice)
        }
        return true
    }

    /**
     * r11 ②：本地重建替换 —— 引擎 preedit 为空（本地预览模式）时唯一能改段的路径。
     *
     * 按音节串算出被替换音节的 digit 偏移，用 T9 映射把新音节编码回去，再让
     * [keyboard.publishLocalCandidates] 用 override 串发布 preedit。只改 preedit/本地候选，
     * 不 commit、不动正文；编辑会话变了就丢弃。
     */
    private fun localRebuildSyllable(index: Int, picked: String, source: String): Boolean {
        if (picked.isEmpty() || !picked.all { it in 'a'..'z' }) return false
        val service = keyboard.imeService() ?: return false
        val editSession = service.inputSessionId
        val preedit = source.trim()
        if (preedit.isEmpty() || !preedit.all { it in 'a'..'z' || it == ' ' }) return false
        val parts = preedit.split(' ').filter { it.isNotEmpty() }.toMutableList()
        if (index !in parts.indices) return false
        val digits = session.digits
        val offset = parts.take(index).sumOf { it.length }
        if (offset + parts[index].length > digits.length) return false
        val newDigits = digits.take(offset) + t9Digits(picked) + digits.drop(offset + parts[index].length)
        if (newDigits.isEmpty()) return false
        parts[index] = picked
        if (digits != newDigits) session.replaceDigits(newDigits)
        session.localSyllableOverride = parts.toList()
        session.pickedSegmentation = NineKeySegmenter.Segmentation(parts.toList(), 0.0)
        session.pickedReading = parts.joinToString("")
        session.pickedInitials = null
        session.selectedLetter = null
        candidates.invalidateSelection()
        scheduleExactReading(parts.size)
        keyboard.publishLocalCandidates(forceSideColumn = true)
        if (service.inputSessionId != editSession) {
            Timber.d("ninekey syllable replace discarded: session changed index=%d", index)
            session.localSyllableOverride = null
            return false
        }
        Timber.d("ninekey syllable replace index=%d -> %s (local rebuild)", index, picked)
        return true
    }

    /** 拼音音节 → 九键 digit 串（abc→2、def→3 … wxyz→9）。 */
    private fun t9Digits(syllable: String): String =
        if (syllable.all { it in 'a'..'z' }) NineKeyCandidateRules.encodeDigits(syllable) else ""
}
