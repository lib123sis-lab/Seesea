/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.FcitxInputMethodService.ContextualUnitOffer
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.EnglishHabitContext
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.input.candidates.ArithmeticEditorPolicy
import org.fcitx.fcitx5.android.input.candidates.UnitConversionSuggestions
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.cursor.CursorTracker

/** Read bounded editor snapshots and revalidate before applying a suggestion. */
internal class EditorContextReader(
    private val service: FcitxInputMethodService,
    private val selection: CursorTracker,
    private val hostComposition: EditorComposition,
    private val active: () -> Boolean,
) {
    private val editorActive get() = active()
    internal fun learningEvidenceSnapshot(stripComposition: Boolean): org.fcitx.fcitx5.android.data.learning.CorrectionLearning.Snapshot? {
        val connection = service.currentInputConnection ?: return null
        return try {
            val request = android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 2048; hintMaxLines = 16 }
            val extracted = connection.getExtractedText(request, 0) ?: return null
            val value = extracted.text ?: return null
            if (extracted.partialStartOffset != -1 || extracted.partialEndOffset != -1 ||
                extracted.startOffset < 0 || value.length > 2048 || extracted.selectionStart != extracted.selectionEnd) return null
            var text = value.toString()
            var cursor = extracted.selectionStart
            if (hostComposition.composing.isNotEmpty()) {
                if (!stripComposition) return null
                val start = hostComposition.composing.start - extracted.startOffset
                val end = hostComposition.composing.end - extracted.startOffset
                if (start < 0 || end < start || end > text.length || cursor !in start..end) return null
                text = text.removeRange(start, end); cursor = start
            } else if (value is android.text.Spanned && value.getSpans(0, value.length, Any::class.java)
                    .any { value.getSpanFlags(it) and android.text.Spanned.SPAN_COMPOSING != 0 }) return null
            if (cursor !in 0..text.length || connection !== service.currentInputConnection) return null
            org.fcitx.fcitx5.android.data.learning.CorrectionLearning.Snapshot(text, extracted.startOffset, cursor)
        } catch (_: Exception) { null }
    }

    /** Sentence context before a proven live host composition; null means unknown. */
    internal fun readEnglishHabitContext(): String? = EnglishHabitContext.read(
        snapshot = ::editorCompositionSnapshot,
        readBefore = { connection, length ->
            (connection as InputConnection).getTextBeforeCursor(length, 0)
        },
    )

    private fun editorCompositionSnapshot(): EnglishHabitContext.Snapshot {
        val caret = selection.latest
        return EnglishHabitContext.Snapshot(
            connection = service.currentInputConnection,
            session = service.inputSessionId,
            editGeneration = service.directEditGeneration,
            preeditGeneration = PreeditLifecycle.currentGeneration,
            preeditActive = PreeditLifecycle.isComposing,
            selectionStart = caret.start,
            selectionEnd = caret.end,
            compositionStart = hostComposition.composing.start,
            compositionEnd = hostComposition.composing.end,
            composition = if (hostComposition.composing.isNotEmpty()) hostComposition.composingText.toString() else null,
        )
    }

    internal fun contextualUnitOffer(suffix: String): ContextualUnitOffer? {
        if (suffix.length !in 1..3 || !UnitConversionSuggestions.knownUnit(suffix) ||
            !editorActive || !service.isInputViewShown || !ArithmeticEditorPolicy.allows(service.currentInputEditorInfo?.inputType) ||
            NineKeyLocalCandidates.preedit() != null) return null
        val editor = editorCompositionSnapshot()
        if (editor.connection == null || editor.selectionStart <= 0 ||
            editor.selectionStart != editor.selectionEnd ||
            (editor.composition != null && editor.composition != suffix)) return null
        val dispatched = service.keyDispatchEpoch
        val before = runCatching {
            EnglishHabitContext.readBounded(
                snapshot = ::editorCompositionSnapshot,
                readBefore = { connection, length ->
                    if (length == 0) "" else (connection as InputConnection).getTextBeforeCursor(length, 0)
                },
                maxContext = UnitConversionSuggestions.ADJACENT_CONTEXT_LIMIT,
                allowPreviewOnly = true,
            )
        }.getOrNull() ?: return null
        if (service.keyDispatchEpoch != dispatched || editor != editorCompositionSnapshot() ||
            editor.connection !== service.currentInputConnection) return null
        val unit = UnitConversionSuggestions.contextualUnit(before, suffix) ?: return null
        return ContextualUnitOffer(suffix, editor, dispatched, unit)
    }

    internal fun commitContextualUnitOffer(offer: ContextualUnitOffer): Boolean {
        val confirmed = contextualUnitOffer(offer.suffix) ?: return false
        if (offer != confirmed || offer.editor.connection !== confirmed.editor.connection) return false
        // The number has already been committed. Only the live unit suffix is replaced.
        service.commitText(org.fcitx.fcitx5.android.input.candidates.NineKeyScript.output(service, offer.unit.replacement))
        service.discardEngineComposition("unit-suffix")
        return true
    }

    internal fun currentArithmeticOffer(): ArithmeticCommittedOffer.Offer? {
        val connection = service.currentInputConnection ?: return null
        val caret = selection.latest
        if (!editorActive || !service.isInputViewShown || !ArithmeticEditorPolicy.allows(service.currentInputEditorInfo?.inputType) ||
            hostComposition.composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null ||
            caret.start != caret.end) return null
        return ArithmeticCommittedSuggestions.current(
            ArithmeticCommittedOffer.Snapshot(service.inputSessionId, connection, service.directEditGeneration, caret.start))
    }

    internal fun commitArithmeticOffer(offer: ArithmeticCommittedOffer.Offer): Boolean {
        if (currentArithmeticOffer() !== offer) return false
        val connection = service.currentInputConnection ?: return false
        val suffix = runCatching { connection.getTextBeforeCursor(offer.suffix.length, 0)?.toString() }.getOrNull()
        if (suffix != offer.suffix || currentArithmeticOffer() !== offer) return false
        val caret = selection.latest
        val snapshot = ArithmeticCommittedOffer.Snapshot(service.inputSessionId, connection, service.directEditGeneration, caret.start)
        if (!ArithmeticCommittedSuggestions.consume(offer, snapshot)) return false
        service.commitDirectText(offer.result)
        return true
    }

}
