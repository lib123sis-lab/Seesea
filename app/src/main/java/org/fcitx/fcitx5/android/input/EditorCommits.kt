/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.StartupTrace
import org.fcitx.fcitx5.android.input.preedit.FinishCommittedHostComposition
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.input.candidates.ArithmeticEditorPolicy
import org.fcitx.fcitx5.android.input.candidates.ArithmeticSuggestions
import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner
import org.fcitx.fcitx5.android.input.preedit.LatinPreeditNormalizer
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.preedit.PreeditTrace
import org.fcitx.fcitx5.android.utils.withBatchEdit
import timber.log.Timber

/** One commit path for native candidates, local keyboards, direct text and translation drafts. */
internal class EditorCommits(
    private val ime: FcitxInputMethodService,
    private val composition: EditorComposition,
    private val undo: EditorUndo,
    private val learningEvidence: org.fcitx.fcitx5.android.input.learning.LearningEvidenceObserver,
    private val keyboard: () -> InputView?,
) {
    private val selection = composition.selection

    fun commit(
        rawText0: String,
        cursor: Int,
        arithmeticToken: Long?,
        verifiedRemainder: CommitRemainderPlanner.Plan? = null,
        nativeCandidate: Boolean = false,
        fromEngine: Boolean = false,
        localRemainder: String? = null,
        pendingCode: String? = null,
    ): Boolean {
        undo.dropRecovery()
        val dispatch = ime.keyDispatchEpoch
        val hadPending = composition.partial.pending.isNotEmpty()
        val text = prepareText(rawText0, cursor, arithmeticToken, fromEngine) ?: return false
        learningEvidence.directCommit()
        val ic = ime.currentInputConnection ?: return false
        val plan = LatinPreeditNormalizer.commitPlan(
            text = text,
            cursor = cursor,
            hasComposition = composition.composing.isNotEmpty(),
            composingText = composition.composingText.toString(),
            nineKeyLocalPreedit = NineKeyLocalCandidates.preedit() != null
        )
        val payload = plan.payload
        val payloadCursor = plan.payloadCursor
        val arithmeticCaret = selection.latest
        val arithmeticStart = arithmeticCaret.start
        val arithmeticOwner = ime.inputSessionId
        val arithmeticMovement = ime.directEditGeneration
        fun ownsPendingWord() = ic === ime.currentInputConnection &&
            arithmeticOwner == ime.inputSessionId && arithmeticMovement == ime.directEditGeneration &&
            dispatch == ime.keyDispatchEpoch && !ime.searchKeys.awaitingRestart
        val arithmeticEligible = arithmeticToken != null && arithmeticToken == ArithmeticCommittedSuggestions.epoch() &&
            composition.editorActive && ime.isInputViewShown && payload == "=" && payloadCursor == -1 && ArithmeticEditorPolicy.allows(ime.currentInputEditorInfo?.inputType) &&
            composition.composing.isEmpty() && !PreeditLifecycle.isComposing && NineKeyLocalCandidates.preedit() == null &&
            arithmeticCaret.start == arithmeticCaret.end && arithmeticCaret.start >= 0
        if (rawText0 == "=" || arithmeticToken != null) ime.traceArithmeticOffer {
            "plan token=$arithmeticToken epoch=${ArithmeticCommittedSuggestions.epoch()} eligible=$arithmeticEligible " +
                "visible=${ime.isInputViewShown} editing=${composition.editorActive} cursor=${arithmeticCaret.start}/${arithmeticCaret.end} " +
                "payloadCursor=$payloadCursor explicitEqual=${payload == "="} acceptsType=${ArithmeticEditorPolicy.allows(ime.currentInputEditorInfo?.inputType)} " +
                "composing=${composition.composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null}"
        }
        val committedComposition = composition.composingText.toString()
        // 三.4: the candidate-session code, captured before any branch resets the composition.
        val learningCode = pendingCode ?: composition.currentSessionCode()
        // Spellings that must never be painted again once this commit lands: the composition we
        // are about to replace plus whatever the keyboard itself was showing (nine-key letters).
        // The local keyboard can publish the next syllables before the asynchronous
        // reset finishes. They belong to the remainder, never to the committed prefix.
        val keepLocal = !localRemainder.isNullOrEmpty() && localRemainder == NineKeyLocalCandidates.code() &&
            NineKeyLocalCandidates.hasLocalChips() && NineKeyLocalCandidates.preview() != null
        val localPreeditBefore = if (keepLocal) null else NineKeyLocalCandidates.preedit()
        // 唯一出口记账：本函数是所有文本落屏路径（引擎 CommitStringEvent、候选、符号页
        // CommitAction、commitDirectText 包装）的汇合点，payload 就是真正进编辑器的文本。
        // `@` 之后要弹邮箱后缀，提交任何其它字符则立刻收起，所以只需要看最后一字符。
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.noteCommitted(
            payload,
            // G85：26 键的 `@` 是立即上屏的，本地部分的字母是逐字上屏的、不在这次 payload 里
            // （`zhang` 早就落屏了，这次只落 `@`）。把落屏前光标前的文本一并交出去，状态机
            // 只取末尾那串小写字母，用来给「本地部分补全」chip 找输入。
            runCatching { ic.getTextBeforeCursor(64, 0)?.toString() }.getOrNull()
        )
        if (payload.isEmpty()) {
            finishEmptyCommit(ic, committedComposition, localPreeditBefore)
            return false
        }
        val start = composition.commitStart(committedComposition)
        val hostHasComposition = committedComposition.isNotEmpty() && runCatching {
            ic.getTextBeforeCursor(committedComposition.length, 0)?.toString() == committedComposition
        }.getOrDefault(false)
        if (pendingCode != null && !ownsPendingWord()) return false
        undo.commitHistory.record(ime, payload, start, ime.currentInputEditorInfo, ime.inputSessionId, ime.directEditGeneration, ic)
        val skipHostWrite = plan.finishComposing && hostHasComposition
        val committedSpellings = if (plan.finishComposing) {
            listOf(
                LatinPreeditNormalizer.mergeComposition(committedComposition),
                localPreeditBefore,
                NineKeyLocalCandidates.takeCommitLetters()
            )
        } else {
            listOfNotNull(committedComposition, pendingCode)
        }
        val remainderPlan = if (payloadCursor == -1 && !skipHostWrite) {
            verifiedRemainder ?: CommitRemainderPlanner.plan(committedComposition, payload)
        } else {
            CommitRemainderPlanner.Plan.finish(if (skipHostWrite) "finish-composing" else "cursor")
        }
        if (plan.finishComposing || pendingCode != null) {
            composition.commitPreeditGuard.recordAll(committedSpellings)
        } else {
            composition.commitPreeditGuard.record(LatinPreeditNormalizer.mergeComposition(committedComposition))
        }
        if (!keepLocal) {
            NineKeyLocalCandidates.setPreedit(null)
            NineKeyLocalCandidates.setSegmentationPreview(null)
        }
        composition.resetComposingState()
        // Close the composition (and arm the echo of the committed spelling) *before* the host
        // writes: a re-seat done earlier would be invalidated by this transition.
        PreeditLifecycle.commit(committedSpellings)
        var confirmedWord = ""
        if (skipHostWrite) {
            val target = start + (if (payloadCursor == -1) payload.length else payloadCursor)
            ic.withBatchEdit {
                if (selection.current.start != target) {
                    selection.predict(target)
                    ic.setSelection(target, target)
                }
                FinishCommittedHostComposition.finish(ic)
            }
            composition.resetEnginePreedit("finish-composing")
            if (payloadCursor == -1 && committedComposition == payload) confirmedWord = payload
        } else if (payloadCursor == -1) {
            selection.predict(start + payload.length)
            val hostAccepted = ic.commitText(payload, 1)
            if (pendingCode != null && !ownsPendingWord()) return false
            if (!hostAccepted && (pendingCode != null || verifiedRemainder != null)) return false
            if (hostAccepted && !remainderPlan.reseat) confirmedWord = payload
            if (remainderPlan.reseat && (verifiedRemainder == null || hostAccepted)) {
                composition.seatRemainder(ic, start + payload.length, remainderPlan)
                composition.resyncEngineRemainder(remainderPlan.remainder)
            } else {
                composition.closeHostComposition(ic)
                // Nothing is left to type: libime still owns `committedComposition` unless it is
                // reset here, and it would repaint that preedit on the next frame — the classic
                // "pinyin stays in the strip after the word was committed" residue.
                // Pending words have their own ordered reset behind the queued keystrokes.
                if (pendingCode == null) composition.resetEnginePreedit("partial-commit")
            }
            if (arithmeticToken != null) {
                afterArithmeticCommit(ic, arithmeticToken, arithmeticOwner, arithmeticMovement,
                    arithmeticStart, start, arithmeticEligible, hostAccepted)
            }
        } else {
            val target = start + payloadCursor
            selection.predict(target)
            ic.withBatchEdit {
                commitText(payload, 1)
                setSelection(target, target)
                composition.closeHostComposition(this)
            }
            composition.resetEnginePreedit("cursor-commit")
        }
        if (pendingCode != null && !ownsPendingWord()) return false
        // Clear pending key previews only for the same editor and cursor generation.
        if (ic === ime.currentInputConnection && arithmeticOwner == ime.inputSessionId &&
            arithmeticMovement == ime.directEditGeneration) {
            runCatching { keyboard()?.onHostCommit() }
                .onFailure { Timber.w(it, "Failed to clear pending key preview") }
        }
        PreeditTrace.commit(payload, committedComposition, NineKeyLocalCandidates.preedit())
        undo.learning.rememberCommittedForLearning(payload, learningCode)
        if (nativeCandidate && confirmedWord == payload && !skipHostWrite && !hadPending &&
            payload == rawText0 && localPreeditBefore == null && committedComposition.replace(" ", "") == learningCode &&
            arithmeticCaret.start == arithmeticCaret.end && start >= 0 && PinyinRecovery.eligible(payload, learningCode) &&
            undo.canRecoverPinyin() && dispatch == ime.keyDispatchEpoch && ic === ime.currentInputConnection &&
            arithmeticOwner == ime.inputSessionId && arithmeticMovement == ime.directEditGeneration) {
            undo.armRecovery(payload, learningCode, start, ic, dispatch)
        }
        keyboard()?.post { keyboard()?.refreshEmojiSuggestion() }
        return true
    }

    private fun prepareText(rawText0: String, cursor: Int, arithmeticToken: Long?, fromEngine: Boolean): String? {
        val rawText = composition.partial.consume(rawText0, cursor, fromEngine) ?: return null
        // libime can hand us a bare ESC right after an explicit `sendKey(Escape)` reset (the last
        // preedit-trace in a user bundle showed exactly `committed="\u001b"`). Committing a control
        // character leaves invisible junk in the editor and breaks the host's own backspace and
        // selection handling, so C0 controls never reach the input connection.
        val controlFree = rawText.filterNot { it < ' ' && it != '\n' && it != '\t' }
        if (controlFree.isEmpty()) return null
        if (arithmeticToken == null) ArithmeticCommittedSuggestions.inputDispatched()
        // 首次打字延迟 trace：第一次真正上屏（首键 → 候选 → 上屏 的最后一段）。
        StartupTrace.markOnce("ime.firstCommit")
        // Honor the same user switch as English candidate handling, and never rewrite secrets,
        // addresses or fields that request no suggestions. Unknown cursor context keeps the text.
        val habit = org.fcitx.fcitx5.android.input.candidates.EnglishHabit
        val inputType = ime.currentInputEditorInfo?.inputType
        val habitsEnabled = ime.isEnglishKeyboardActive() && runCatching { habit.enabled(ime) }.getOrDefault(false)
        return habit.applyIfPermitted(controlFree, inputType, ime.isEnglishKeyboardActive(), habitsEnabled) {
            ime.readEnglishHabitContext()
        }
    }

    private fun finishEmptyCommit(ic: InputConnection, committedComposition: String, localPreeditBefore: String?) {
        // P0-2: never hand "" to InputConnection.commitText(). WeChat/QQ read an empty commit
        // as "replace the whole composing region", so a rapid candidate tap (no preedit, no
        // selection) could erase the text around the caret. Close the composition instead, and
        // clear any composing span first so libime's letters are not committed verbatim.
        composition.closeHostComposition(ic)
        // An empty commit still ends the candidate session: drop the keyboard preview,
        // otherwise the nine-key letters stay above the strip with no composition behind them.
        NineKeyLocalCandidates.setPreedit(null)
        NineKeyLocalCandidates.setSegmentationPreview(null)
        composition.resetComposingState()
        PreeditLifecycle.commit(listOf(committedComposition, localPreeditBefore))
        composition.resetEnginePreedit("empty-payload")
        PreeditTrace.commit(
            committed = "",
            preeditBefore = committedComposition,
            previewAfter = NineKeyLocalCandidates.preedit()
        )
    }

    private fun afterArithmeticCommit(
        ic: InputConnection,
        arithmeticToken: Long,
        arithmeticOwner: Long,
        arithmeticMovement: Long,
        arithmeticStart: Int,
        start: Int,
        arithmeticEligible: Boolean,
        hostAccepted: Boolean,
    ) {
        ime.traceArithmeticOffer {
            "host accepted=$hostAccepted start=$start expected=$arithmeticStart " +
                "caret=${selection.latest.start}/${selection.latest.end} " +
                "owner=${arithmeticOwner == ime.inputSessionId} sameConnection=${ic === ime.currentInputConnection} " +
                "sameMovement=${arithmeticMovement == ime.directEditGeneration} currentEpoch=${ArithmeticCommittedSuggestions.epoch()}"
        }
        if (!arithmeticEligible || !hostAccepted || start != arithmeticStart) return
        fun current() = arithmeticToken == ArithmeticCommittedSuggestions.epoch() &&
            arithmeticOwner == ime.inputSessionId && arithmeticMovement == ime.directEditGeneration &&
            ic === ime.currentInputConnection && selection.latest.start == start + 1 && selection.latest.end == start + 1
        if (!current()) return
        val before = runCatching {
            ic.getTextBeforeCursor(ArithmeticSuggestions.MAX_LENGTH + 2, 0)?.toString()
        }.getOrNull()
        // A read-back may race an editor change or a new dispatch. Only publish for the same caret.
        if (!current() || !composition.editorActive || !ime.isInputViewShown ||
            !ArithmeticEditorPolicy.allows(ime.currentInputEditorInfo?.inputType)) return
        ArithmeticCommittedSuggestions.publish(
            ArithmeticCommittedOffer.Snapshot(arithmeticOwner, ic, arithmeticMovement, start + 1),
            before, accepted = true, safe = true, composing = false, collapsed = true,
            epoch = arithmeticToken)
        ime.traceArithmeticOffer {
            "publish length=${before?.length} terminalEqual=${before?.endsWith('=')} active=${ime.currentArithmeticOffer() != null}"
        }
    }
}
