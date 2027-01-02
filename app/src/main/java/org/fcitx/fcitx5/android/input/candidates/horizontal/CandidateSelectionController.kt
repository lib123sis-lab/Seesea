/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.core.NativeCommitSignal
import org.fcitx.fcitx5.android.data.emoji.RecentEmoji
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.candidates.ContextCorrection
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.candidates.EnglishHabit
import org.fcitx.fcitx5.android.input.candidates.LatinCandidates
import org.fcitx.fcitx5.android.input.candidates.CandidateSession
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.data.ranking.LearningRecords
import org.fcitx.fcitx5.android.data.telemetry.InputTelemetry
import org.fcitx.fcitx5.android.data.telemetry.TelemetryLayer
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.utils.MainThreadBudget
import org.mechdancer.dependency.manager.must
import timber.log.Timber

internal class CandidateSelectionController(private val host: Host,
    private val queries: StripCandidateQueries,
    private val clearEmojiExpiry: () -> Unit,
    private val paging: StripPagingController) {
    interface Host {
        fun candidateText(index: Int, raw: String): String
        val context: Context
        val view: RecyclerView
        val adapter: HorizontalCandidateViewAdapter
        val service: FcitxInputMethodService
        val windowManager: InputWindowManager
        val candidateRevision: Long
        val candidateSession: CandidateSession
        val engineTexts: Array<String>
        val lastSnapshotTexts: Array<String>
        val lastSnapshotIndices: IntArray
        val lastCode: String
        val englishMode: Boolean
        val panelPreedit: String
        val previewAhead: Boolean
        val latinRawPreedit: String
        val preeditHadCommittedPart: Boolean
        val contextualUnitOffer: FcitxInputMethodService.ContextualUnitOffer?
        val arithmeticCommittedIndex: Int
        val contextualUnitIndex: Int
        val auxIndexBase: Int
        val emojiAuxIndex: Int
        val emojiRecommendIndex: Int
        fun t9EnglishActive(): Boolean
        fun latinPanelVisible(): Boolean
        fun openEmojiPicker()
        fun refreshExpanded(count: Int)
        fun requestRender()
        fun saveCommittedSegment(word: String)
        fun saveRecentEmoji(items: List<String>)
        fun clearOffer()
    }

    private fun captureCandidateTicket(index: Int, text: String, revision: Long): CandidateTicket? {
        val connection = host.service.currentInputConnection ?: return null
        if (index < 0 || text.isEmpty() || revision != host.candidateRevision) return null
        return CandidateTicket(index, text, revision, host.service.inputSessionId, host.service.directEditGeneration, connection)
    }

    private fun candidateTicketCurrent(ticket: CandidateTicket): Boolean {
        return ticket.current(host.candidateRevision, host.service.inputSessionId, host.service.directEditGeneration,
            host.service.currentInputConnection, host.service.isInputViewShown && host.view.isAttachedToWindow)
    }

    private fun looksLikeForget(actionText: String?): Boolean =
        actionText != null &&
            (actionText.contains("忘") || actionText.contains("forget", ignoreCase = true))

    /**
     * Hide a word from the candidate strip without touching the engine. Engine indices stay valid,
     * so the adapter drops the row by its native index instead of reloading the list.
     */
    private fun hideCandidate(ticket: CandidateTicket) {
        HiddenCandidates.hide(ticket.text)
        host.service.characterAction(CharacterActionPolicy.Action.SUCCESS)
        host.view.post {
            host.adapter.removeNative(ticket.index)
            host.refreshExpanded(host.view.childCount)
        }
    }

    /**
     * Item 31: forget a keyboard-local word through the same durable hidden-word store the engine
     * branch uses, then drop it from the current composition.
     */
    fun forgetLocalCandidate(text: String) {
        HiddenCandidates.hide(text)
        NineKeyLocalCandidates.remove(text)
        NineKeyLocalCandidates.notifyForgotten()
        host.service.characterAction(CharacterActionPolicy.Action.SUCCESS)
        host.requestRender()
    }

    /** Never defer a mutable ViewHolder index. Native keys ahead of the tap may already have changed the list. */
    private fun dispatchCandidate(ticket: CandidateTicket, actionId: Int? = null, actionText: String? = null) {
        if (!candidateTicketCurrent(ticket)) return dropCandidateAction(actionId, actionText, "ticket-stale")
        val selectionCode = host.lastCode
        val shown = if (actionId == null) host.engineTexts.toList() else emptyList()
        host.service.postFcitxJob {
            if (!candidateTicketCurrent(ticket)) return@postFcitxJob dropCandidateAction(actionId, actionText, "ticket-stale-async")
            val client = clientPreeditCached.toString()
            val panel = inputPanelCached.preedit.toString()
            if (client.isEmpty() && panel.isEmpty()) return@postFcitxJob dropCandidateAction(actionId, actionText, "preedit-empty")
            if (actionId != null && getCandidateActions(ticket.index).none { it.id == actionId && it.text == actionText }) return@postFcitxJob dropCandidateAction(actionId, actionText, "action-missing")
            if (actionId != null && getCandidates(ticket.index, 1).firstOrNull() != ticket.text) return@postFcitxJob dropCandidateAction(actionId, actionText, "candidate-changed")
            if (!candidateTicketCurrent(ticket) || client != clientPreeditCached.toString() || panel != inputPanelCached.preedit.toString())
                return@postFcitxJob dropCandidateAction(actionId, actionText, "state-changed")
            if (actionId == null) {
                val commitStart = System.nanoTime()
                val commitSeqBefore = NativeCommitSignal.seq
                val committed = selectCandidateIfMatches(ticket.index, ticket.text, client, panel)
                // 26 键部分提交：引擎的 select 只把 preedit 推进到下个音节，并不发 CommitString
                //（真机实测：选「成」后 preedit 变 long，宿主一个字节都没收到，下一次才落屏「隆」）。
                // 引擎同步回调过 commit 时 seq 会变化；没变化就说明这一下没落屏，先暂存，
                // 等下一次落屏并进去，这样连选两个字得到「成隆」而不是只剩「隆」。
                if (!committed) return@postFcitxJob dropCandidateAction(null, null, "engine-rejected")
                if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "selected index=" + ticket.index)
                val partial = NativeCommitSignal.seq == commitSeqBefore
                if (partial) {
                    // Only a confirmed partial pick can supply context for the next syllables.
                    host.saveCommittedSegment(ticket.text)
                    host.service.stashPendingPartialText(ticket.text)
                }
                // R1: the text is committed first; learning is queued on the ranking writer thread
                // so a lazy load or trim scan can never sit between the tap and `commitText`.
                // A partial choice must neither learn the whole code nor penalize its full matches.
                if (!partial && selectionCode.isNotEmpty() && PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) {
                    runCatching {
                        notePassedOver(ticket.index, ticket.text, selectionCode, shown)
                        UserCandidateRanker.get(host.context)
                            .recordAsync(ticket.text, selectionCode, UserCandidateRanker.Kind.SELECT)
                    }
                }
                host.service.characterAction(
                    org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.SUCCESS
                )
                MainThreadBudget.record("candidate-commit", System.nanoTime() - commitStart)
            }
            else {
                timber.log.Timber.i("candidate action %s (%d) triggered at %d", actionText, actionId, ticket.index)
                triggerCandidateAction(ticket.index, actionId)
                // The engine's forget action only lowers its own C2 score, the dictionary word
                // stays ranked. Hiding it here is what the user actually sees.
                if (looksLikeForget(actionText)) hideCandidate(ticket)
            }
        }
    }

    /** A dropped candidate action must say why; empty logcat used to look like「忘记词汇无效」. */
    private fun dropCandidateAction(actionId: Int?, actionText: String?, reason: String) {
        timber.log.Timber.i("candidate tap dropped: text=%s action=%s(%s) reason=%s", actionText, actionId, actionText, reason)
    }

    /**
     * G85：删掉光标前的「本地部分 + `@`」（`zhang@`），给完整地址 chip 腾位置。
     *
     * 只在光标前确实以 `@` 结尾时动手；往前只吃邮箱本地部分允许的 ASCII 字符
     * （字母/数字/`.`/`-`/`_`/`+`），碰到汉字或空格就停——绝不删到别的内容。读不到
     * 输入连接或形状不符时什么都不做，退回原来的追加语义。
     */
    private fun deleteTypedLocalPart() {
        val ic = host.service.currentInputConnection ?: return
        val before = runCatching { ic.getTextBeforeCursor(64, 0)?.toString() }
            .getOrNull().orEmpty()
        if (!before.endsWith("@")) return
        var start = before.length - 1
        while (start > 0) {
            val c = before[start - 1]
            val localChar = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' ||
                c == '.' || c == '-' || c == '_' || c == '+'
            if (!localChar) break
            start--
        }
        val count = before.length - start
        if (count <= 0) return
        ic.deleteSurroundingText(count, 0)
    }

    private fun commitAuxiliary(index: Int, text: String, wholeReading: Boolean = false, literal: Boolean = false,
                                pendingCode: String? = null): Boolean {
        if (text.isEmpty()) return false
        // G50：纠错 chip 的显示文本是「→X」，真正要上屏的是箭头后的 X（没有前导符号的
        // chip 原样提交）。这里只改「上屏的是什么」，不碰已上屏内容，也不改输入的 preedit。
        val word = if (literal) text else ContextCorrection.wordOfChip(text) ?: text
        // G85：邮箱行里的「本地部分补全」chip 是完整地址（`zhangwei@qq.com`），而 `@` 已经
        // 上屏、编辑器里已经有 `zhang@`；直接追加会拼成 `zhang@zhangwei@qq.com`。这里先把
        // 光标前那段「本地部分 + @」删掉，再把完整地址上屏，语义才是「补全本地部分」。
        // 裸后缀（`qq.com`）不在邮箱行的完整地址集合里，行为不变；`zhang@qq.com` 这类
        // preedit 路径的完整地址也不在（那时 preedit 还没上屏，commitText 会整段替换）。
        if (!literal && text.contains('@') && paging.emailPageChips.any { it == text }) {
            runCatching { deleteTypedLocalPart() }
        }
        val outgoing = EnglishHabit.applyIfPermitted(
            text = host.candidateText(index, word),
            inputType = host.service.currentInputEditorInfo?.inputType,
            englishKeyboard = host.englishMode,
            enabled = host.englishMode && runCatching { EnglishHabit.enabled(host.context) }.getOrDefault(false),
        ) {
            host.service.readEnglishHabitContext()
        }
        // Same rule as nine-key chips: commit first, then discard the engine composition. The
        // service owns the "Escape first, reset second" order; a bare reset() here would commit the
        // leftover preedit into the editor.
        val selectionCode = pendingCode ?: host.lastCode
        val committed = runCatching {
            if (wholeReading) host.service.commitWholeReading(outgoing, pendingCode)
            else {
                host.service.commitText(outgoing)
                true
            }
        }
            .onFailure { timber.log.Timber.w(it, "aux chip commit failed") }
        if (!committed.getOrDefault(false)) return false
        // The pending letters already precede this barrier. A new tap must not cancel it.
        host.service.discardEngineComposition("aux-chip", orderedClear = pendingCode != null)
        if (selectionCode.isNotEmpty() && PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) {
            runCatching {
                UserCandidateRanker.get(host.context).recordAsync(
                    word,
                    selectionCode,
                    UserCandidateRanker.Kind.SELECT,
                    LearningRecords.nineKeyAlias(selectionCode)
                )
            }
        }
        host.service.characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.SUCCESS)
        return true
    }

    /**
     * B4: every visible word above the one the user picked counts as passed over. Three passes
     * halve its weight; picking it clears the pending count. Kept to a few entries per tap.
     */
    private fun notePassedOver(index: Int, selected: String, code: String = host.lastCode,
                               shown: List<String> = if (index < 0) NineKeyLocalCandidates.texts() else host.engineTexts.toList()) {
        if (!PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) return
        if (code.isEmpty()) return
        val ranker = runCatching { UserCandidateRanker.get(host.context) }.getOrNull() ?: return
        val position = if (index < 0) -1 - index else index
        // 三.4: learn per-app, so a word picked in one app does not jump in another.
        val pkg = runCatching { host.service.currentInputEditorInfo?.packageName }.getOrNull()
        if (position > 0) {
            shown.take(position).forEach {
                if (it.isNotBlank() && it != selected) ranker.notePassedOver(it, code, pkg)
            }
        }
        if (selected.isNotBlank()) ranker.noteSelected(selected, code, pkg)
    }

    // A retained frame may still receive taps while the engine is editing a suffix.
    fun rewritingSegment() =
        (host.windowManager.currentInputWindow as? BaseExpandedCandidateWindow<*>)?.segmentRewriteInFlight == true

    /** The keyboard resolves known labels itself. Extra T9 rows are committed literally. */
    internal fun nineKeySelection(index: Int, raw: String): String =
        if (!NineKeyScript.isTraditional || raw in NineKeyLocalCandidates.expandedTexts()) raw
        else host.candidateText(index, raw)

    /** Space must follow a reranked local head just like a tap, without sending a second space. */
    internal fun selectLocalPinyinHead(): Boolean {
        if (host.englishMode || host.t9EnglishActive() || host.preeditHadCommittedPart ||
            host.panelPreedit.isEmpty() || rewritingSegment() || NineKeyLocalCandidates.hasLocalChips()
        ) return false
        val index = host.adapter.nativeIndices.firstOrNull() ?: return false
        val text = host.adapter.candidates.firstOrNull() ?: return false
        if (isPendingWordIndex(index) || index >= 0 || (index != MATH_SYMBOL_INDEX && text.none { it in '㐀'..'鿿' }) ||
            HiddenCandidates.isHidden(text)) return false
        val live = host.service.currentPreeditCode
        if (live.isBlank() || live.filter { it in 'a'..'z' } != host.panelPreedit.filter { it in 'a'..'z' }) return false
        selectionAction(index, text).invoke()
        return true
    }

    internal fun selectEditedPhrase(phrase: String) = selectionAction(PERSONAL_INDEX_BASE, phrase)

    private fun localTap(commit: () -> Unit): () -> Unit {
        val service = host.service
        val tap = LocalCandidateTap(service.currentInputConnection, service.inputSessionId,
            service.directEditGeneration, NineKeyLocalCandidates.code(), NineKeyLocalCandidates.pinReading(),
            NineKeyLocalCandidates.preview())
        return {
            if (tap.consume(service.currentInputConnection, service.inputSessionId, service.directEditGeneration,
                    NineKeyLocalCandidates.code(), NineKeyLocalCandidates.pinReading(), NineKeyLocalCandidates.preview())) {
                // An exception may happen after the editor accepted the text. Never retry it literally.
                runCatching(commit).onFailure { host.requestRender() }
            } else host.requestRender()
        }
    }

    internal fun commitPendingWord(index: Int, word: String, code: String): Boolean {
        if (rewritingSegment() || host.englishMode || host.preeditHadCommittedPart ||
            host.t9EnglishActive() || NineKeyLocalCandidates.hasLocalChips() ||
            HiddenCandidates.isHidden(word)) return false
        return commitAuxiliary(index, word, wholeReading = true, literal = true, pendingCode = code)
    }

    fun selectionAction(index: Int, text: String): () -> Unit {
        val action = bindSelection(index, text)
        val code = host.panelPreedit
        val stem = if ((index >= 0 || isCommonIndex(index)) && text.length in 2..8 &&
            host.service.fullPinyinActive && !host.englishMode && !host.preeditHadCommittedPart &&
            !NineKeyLocalCandidates.hasLocalChips()) WaitingPrefix.stem(code) else null
        if (stem == null) return { if (!host.previewAhead && !rewritingSegment()) action() }
        val service = host.service
        val owner = org.fcitx.fcitx5.android.utils.EditorIdentity(service.inputSessionId,
            service.directEditGeneration, service.currentInputConnection)
        val epoch = service.keyDispatchEpoch
        return select@{
            if (host.previewAhead || rewritingSegment()) return@select
            if (code != host.panelPreedit || epoch != service.keyDispatchEpoch ||
                !owner.matches(service.inputSessionId, service.directEditGeneration, service.currentInputConnection) ||
                !service.fullPinyinActive || HiddenCandidates.isHidden(text)) {
                host.requestRender()
                return@select
            }
            // A correction and a native ticket can share the same label. A tap on a
            // verified stem must not consume the onset, even if those tickets swap.
            val common = CommonReadings.current
            if (text !in common.exactWords(code) &&
                (text in common.exactWords(stem) || RemainderCandidateFilter.pinyinOf(text) == stem)) {
                val prefix = VerifiedSentencePrefix(text, code, code.takeLast(1))
                if (!service.commitVerifiedSentencePrefix(prefix)) host.requestRender()
            } else action()
        }
    }

    private fun bindSelection(index: Int, text: String): () -> Unit {
        if (isPendingWordIndex(index)) return { host.requestRender() }
        if (isContractionIndex(index)) {
            val connection = host.service.currentInputConnection
            val session = host.service.inputSessionId
            val edit = host.service.directEditGeneration
            val raw = host.service.appliedHostComposition()
            return {
                if (connection != null && connection === host.service.currentInputConnection &&
                    session == host.service.inputSessionId && edit == host.service.directEditGeneration &&
                    !raw.isNullOrEmpty() && raw == host.service.appliedHostComposition() &&
                    EnglishHabit.permitted(true, host.englishMode, host.service.currentInputEditorInfo?.inputType) &&
                    !host.t9EnglishActive() && text in EnglishContractions.offers(raw) &&
                    !HiddenCandidates.isHidden(text)
                ) host.service.commitEnglishContraction(raw, text) else host.requestRender()
            }
        }
        if (index == VERIFIED_SENTENCE_PREFIX_INDEX) {
            val prefix = queries.sentences.nativeSentenceAlternatives.verifiedPrefix?.takeIf { it.text == text }
            val connection = host.service.currentInputConnection
            val session = host.service.inputSessionId
            val edit = host.service.directEditGeneration
            val code = host.panelPreedit
            return {
                if (prefix == null || connection == null || connection !== host.service.currentInputConnection ||
                    session != host.service.inputSessionId || edit != host.service.directEditGeneration ||
                    host.panelPreedit != code || queries.sentences.nativeSentenceAlternatives.verifiedPrefix != prefix ||
                    HiddenCandidates.isHidden(text) || !host.service.commitVerifiedSentencePrefix(prefix)
                ) {
                    host.requestRender()
                }
            }
        }
        if (index == NineKeyLocalCandidates.PLACEHOLDER_INDEX) return {}
        val initialFallback = index in (INITIAL_INDEX_BASE - 7)..INITIAL_INDEX_BASE
        if (initialFallback || isCommonIndex(index) || index <= PERSONAL_INDEX_BASE) {
            val connection = host.service.currentInputConnection
            val session = host.service.inputSessionId
            val edit = host.service.directEditGeneration
            val code = host.panelPreedit
            return {
                if (connection != null && connection === host.service.currentInputConnection &&
                    session == host.service.inputSessionId && edit == host.service.directEditGeneration &&
                    code.isNotEmpty() && code == host.panelPreedit && !host.preeditHadCommittedPart &&
                    !host.englishMode && !host.t9EnglishActive() && !HiddenCandidates.isHidden(text) &&
                    !NineKeyLocalCandidates.hasLocalChips()
                ) {
                    recordTelemetry(index, text, TelemetryLayer.OTHER)
                    val hit = queries.hitFor(code, text)
                    val learn = hit != null && PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)
                    val committed = commitAuxiliary(index, text, wholeReading = true,
                        literal = initialFallback || index == MATH_SYMBOL_INDEX || index <= PERSONAL_INDEX_BASE)
                    if (learn && committed && session == host.service.inputSessionId)
                        AdaptiveCorrection.learn(host.service, code, requireNotNull(hit))
                } else host.requestRender()
            }
        }
        if (index in nativeAlternativeIndices) {
            val connection = host.service.currentInputConnection
            val session = host.service.inputSessionId
            val edit = host.service.directEditGeneration
            val code = host.panelPreedit
            return {
                if (connection != null && connection === host.service.currentInputConnection &&
                    session == host.service.inputSessionId && edit == host.service.directEditGeneration &&
                    host.panelPreedit == code && text in queries.sentences.nativeSentenceAlternatives.words &&
                    !HiddenCandidates.isHidden(text)
                ) {
                    recordTelemetry(index, text, TelemetryLayer.OTHER)
                    commitAuxiliary(index, text)
                } else host.requestRender()
            }
        }
        if (index == host.arithmeticCommittedIndex) {
            val offer = host.service.currentArithmeticOffer()
            return {
                if (offer == null || offer.result != text || !host.service.commitArithmeticOffer(offer)) host.requestRender()
            }
        }
        if (index == host.contextualUnitIndex) {
            val offer = host.contextualUnitOffer?.takeIf { it.unit.display == text }
            return {
                if (offer == null || host.panelPreedit != offer.suffix || !host.service.commitContextualUnitOffer(offer)) {
                    host.requestRender()
                } else if (host.contextualUnitOffer === offer) host.clearOffer()
            }
        }
        // 二.7：😊 入口 chip 不是候选，点一下展开表情窗（复用现有 PickerWindow，不改候选）。
        if (CandidateEmoji.isEntry(index)) return { host.openEmojiPicker() }
        if (paging.deepActive && paging.deepIndices.contains(index)) {
            val event = paging.deepEvent
            val ticket = captureCandidateTicket(index, text, host.candidateRevision)
            val client = paging.deepClient
            val panel = paging.deepPanel
            val selectionCode = host.lastCode
            return {
                if (event != null && ticket != null && candidateTicketCurrent(ticket)) {
                    host.service.postFcitxJob {
                        if (!candidateTicketCurrent(ticket)) return@postFcitxJob
                        val before = NativeCommitSignal.seq
                        val committed = selectCandidateForEvent(event, index, text, client, panel)
                        if (committed) {
                            if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "selected index=" + index)
                            if (NativeCommitSignal.seq == before) {
                                host.saveCommittedSegment(text)
                                host.service.stashPendingPartialText(text)
                            } else if (selectionCode.isNotEmpty() && PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) {
                                runCatching { UserCandidateRanker.get(host.context).recordAsync(text, selectionCode, UserCandidateRanker.Kind.SELECT) }
                            }
                            host.service.characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.SUCCESS)
                        }
                    }
                }
            }
        }
        if (LatinCandidates.isLatinIndex(index)) {
            val connection = host.service.currentInputConnection ?: return { host.requestRender() }
            val ticket = LatinCandidates.Ticket(
                host.service.inputSessionId, host.service.directEditGeneration, host.candidateRevision,
                connection, host.latinRawPreedit, index, text, PreeditLifecycle.currentGeneration
            )
            return {
                if (!host.preeditHadCommittedPart && LatinCandidates.current(
                        ticket, host.service.inputSessionId, host.service.directEditGeneration, host.candidateRevision,
                        host.service.currentInputConnection, host.latinRawPreedit, host.panelPreedit,
                        host.service.isInputViewShown && host.view.isAttachedToWindow,
                        host.lastSnapshotTexts, host.lastSnapshotIndices, host.service.appliedHostComposition(),
                        host.latinPanelVisible(), PreeditLifecycle.currentGeneration
                    )) {
                    recordTelemetry(index, text, TelemetryLayer.OTHER)
                    commitAuxiliary(index, text)
                } else host.requestRender()
            }
        }
        // Strip the display-only correction arrow when committing or learning.
        val word = ContextCorrection.wordOfChip(text) ?: text
        // Auxiliary chips (correction/English/emoji) are keyboard-owned but not nine-key local.
        // G13: the recommended emoji is plain text for the editor — commit it directly and forget
        // the offer; it must not go through NineKeyLocalCandidates (that commits Chinese words).
        if (index == host.emojiRecommendIndex) {
            return {
                val valid = InputToolPreferences.emojiRecommendEnabled(host.context) &&
                    !PasswordFieldPolicy.isPassword(host.service.currentInputEditorInfo) &&
                    host.service.currentInputConnection != null &&
                    EmojiRecommendation.remainingMs(host.service.inputSessionId, host.service.directEditGeneration, connection = host.service.currentInputConnection) != null &&
                    EmojiRecommendation.pendingSuggestion()?.emoji == text
                if (valid && EmojiRecommendation.consumePending() != null) {
                    clearEmojiExpiry()
                    recordTelemetry(index, text, TelemetryLayer.EMOJI)
                    commitAuxiliary(index, text)
                } else host.requestRender()
            }
        }
        if (index <= host.auxIndexBase || index == host.emojiAuxIndex) {
            val code = host.panelPreedit
            return commit@{
                if (code.isNotEmpty() && code != host.panelPreedit) {
                    host.requestRender()
                    return@commit
                }
                // 二.7：从候选条点选的 emoji 记入最近使用，😊 入口下次显示它。
                if (index == host.emojiAuxIndex) {
                    runCatching { host.saveRecentEmoji(RecentEmoji.record(host.context, text)) }
                }
                recordTelemetry(index, word, if (index == host.emojiAuxIndex) TelemetryLayer.EMOJI else TelemetryLayer.OTHER)
                // 三.1（m01600 A2）：九键会话下也先把点击交回键盘的 commit(text)，让它清掉
                // 本地会话/预编辑；没有键盘 handler（纯 26 键）时才走候选条自己的提交流程。
                val nineKeyLocal = NineKeyLocalCandidates.preedit() != null ||
                    NineKeyLocalCandidates.hasLocalChips()
                val handled = nineKeyLocal && runCatching {
                    NineKeyLocalCandidates.commit(nineKeySelection(index, word))
                }.getOrDefault(false)
                if (!handled) commitAuxiliary(index, word)
            }
        }
        // Negative indexes are keyboard-local chips; the nine-key keyboard owns their commit.
        if (index < 0) {
            return localTap {
                notePassedOver(index, text)
                // 二.9/三.1: segmented chips and format chips must go back through the keyboard's
                // own commit handler, which consumes only the tapped segment's digits and
                // republishes the remaining run. It falls back to the literal commit below when
                // no keyboard handler is installed (engine-only 26-key composition).
                val handled = NineKeyLocalCandidates.commit(nineKeySelection(index, text))
                if (!handled) commitNineKeyTap(text)
            }
        }
        // 九键的候选是词串，不是引擎的 native index：一旦本地会话存在，任何非负下标都只可能
        // 来自九键 strip / 展开窗镜像。走引擎 ticket 会因 revision / viewShown 变化被判 stale，
        // 实测就是「第一次点不上屏、第二次才上屏」。这里直接提交文本。
        if (AppPrefs.getInstance().internal.nineKeyKeyboard.getValue() &&
            (NineKeyLocalCandidates.preedit() != null || NineKeyLocalCandidates.hasLocalChips())) {
            return localTap {
                notePassedOver(index, text)
                recordTelemetry(index, text, TelemetryLayer.OTHER)
                commitNineKeyTap(text)
            }
        }
        val ticket = captureCandidateTicket(index, text, host.candidateRevision)
            ?: return { host.requestRender() }
        return {
            if (candidateTicketCurrent(ticket)) {
                recordTelemetry(index, text, TelemetryLayer.ENGINE)
                dispatchCandidate(ticket)
            } else host.requestRender()
        }
    }

    /**
     * 本地输入统计的唯一生产侧埋点。
     *
     * 只记长度与位次、不记正文（见 `InputTelemetry` 的隐私约定）；失败静默，绝不影响上屏。
     */
    private fun recordTelemetry(index: Int, text: String, layer: TelemetryLayer) {
        if (text.isEmpty() || !PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) return
        runCatching {
            InputTelemetry.get(host.context).record(
                preeditLength = host.panelPreedit.length,
                topCandidateLength = 0,
                chosenIndex = index.coerceAtLeast(0),
                layer = layer,
                committedLength = text.length,
            )
        }
    }

    /**
     * 九键候选点击的唯一出口。
     *
     * 不走 `dispatchCandidate`：九键候选不是引擎 native index，ticket 一失效就会被判 stale，
     * 用户看到的就是「点了没反应」。这里只做三件事：清本地会话、把文本提交进编辑器、记学习。
     * 提交顺序固定为「先提交、后清会话」，避免 `clearLocalState` 把正在用的 preedit 先清掉。
     */
    private fun commitNineKeyTap(text: String) {
        if (text.isEmpty()) return
        // S1: a tap is only honoured when it belongs to the render the user actually saw. The
        // session cannot veto the commit (the chip was visible), but a stale tap is worth
        // recording: it means the strip re-rendered under the finger.
        val live = host.candidateSession.current()
        val accepted = host.candidateSession.commit(live.token, text)
        if (accepted == null) {
            timber.log.Timber.w(
                "nine-key tap outside live session: staleTaps=%d",
                host.candidateSession.staleTaps
            )
        }
        // Commit synchronously on the main thread *before* any engine reset. `reset()` suspends in
        // the fcitx job and can cancel it, which used to swallow the commit entirely.
        runCatching { host.service.commitText(NineKeyScript.output(host.context, text)) }
            .onFailure {
                timber.log.Timber.w(it, "nine-key tap commit failed")
                host.requestRender()
                return
            }
        // Local chips carry their own preview state; clear it so nothing lingers above the keys.
        runCatching { NineKeyLocalCandidates.clear() }
        // The engine composition still has to go: it is not the chip's text, and letting the next
        // key commit it again is the reported residue. The service Escape-then-resets it for us.
        host.service.discardEngineComposition("nine-key-tap")
        if (host.lastCode.isNotEmpty() && PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) {
            runCatching {
                UserCandidateRanker.get(host.context).recordAsync(
                    text,
                    host.lastCode,
                    UserCandidateRanker.Kind.SELECT,
                    LearningRecords.nineKeyAlias(host.lastCode)
                )
            }
        }
        host.service.characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.SUCCESS)
    }
}
