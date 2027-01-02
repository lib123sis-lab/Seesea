/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.inputmethod.InputConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.TextFormatFlag
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.preedit.ComposingSpanApplier
import org.fcitx.fcitx5.android.input.preedit.ComposingStyle
import org.fcitx.fcitx5.android.input.preedit.CommitPreeditGuard
import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner
import org.fcitx.fcitx5.android.input.preedit.LatinPreeditNormalizer
import org.fcitx.fcitx5.android.input.preedit.PartialCommitRange
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.preedit.PreeditTrace
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.cursor.CursorRange
import org.fcitx.fcitx5.android.input.cursor.CursorTracker
import org.fcitx.fcitx5.android.utils.alpha
import timber.log.Timber

/** Owns the composing span, the partial candidate buffer and serialized engine replay for one IME. */
internal class EditorComposition(
    private val ime: FcitxInputMethodService,
    val selection: CursorTracker,
    private val active: () -> Boolean,
    private val virtualKeyboard: () -> Boolean,
) {
    val editorActive get() = active()

    val composing = CursorRange()

    /**
     * 上一次部分提交后重新落座的剩余拼音（`setComposingText(remainder)`）的起点与文本。
     *
     * 下一次提交时如果 composition 恰好等于这个 remainder，说明 span 就是自己写的，替换起点
     * 必须用它——不能相信可能落后一帧的 `composing.start`（v0.5.8「陈隆只出隆」的根因）。
     */
    private var seatedRemainderStart = -1
    @Volatile private var seatedRemainderText = ""
    private var seatedRemainderKeyEpoch = 0L
    var composingText = FormattedText.Empty
        private set

    /** Ignores the stale preedit event that can follow a candidate commit. */
    val commitPreeditGuard = CommitPreeditGuard()

    var highlightColor: Int = 0x66008577 // material_deep_teal_500 with alpha 0.4

    /** 引擎最近一次 InputPanelEvent 的 preedit，补落屏时用它判断还剩多少拼音要重新落座。 */
    @Volatile
    var latestPanelPreedit: String = ""

    private val partialFlushHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val partialFlushTask = Runnable { flushPendingPartialText("pause") }
    val partial = PartialCommitBuffer { partialFlushHandler.removeCallbacks(partialFlushTask) }

    /** Only trust a seated start for the same spelling. A host cursor update may be one frame behind. */
    fun commitStart(committedComposition: String): Int {
        val tracked = if (seatedRemainderText.isNotEmpty() && seatedRemainderText == committedComposition) {
            seatedRemainderStart
        } else {
            -1
        }
        return PartialCommitRange.resolve(
            composingStart = composing.start,
            composingLength = composingText.length,
            hasComposition = composing.isNotEmpty(),
            selectionLatestStart = selection.latest.start,
            trackedRemainderStart = tracked,
            trackedRemainder = seatedRemainderText,
            committedComposition = committedComposition
        ).start
    }

    fun forgetRemainder() {
        seatedRemainderStart = -1
        seatedRemainderText = ""
    }

    fun detachHostSpan() {
        composing.clear()
        composingText = FormattedText.Empty
        forgetRemainder()
    }

    private fun spelling(value: String, cursor: Int = value.length) =
        FormattedText(arrayOf(value), intArrayOf(TextFormatFlag.HighLight.flag), cursor)

    fun resetComposingState() {
        composing.clear()
        composingText = FormattedText.Empty
        partial.forgetWritten()
        // Single truth for "is a composition open": once the internal state is gone the preedit
        // strip must not paint engine text again until the next non-empty composition applies.
        PreeditLifecycle.onCompositionApplied("")
    }

    /**
     * 三.4: the code the current candidate session was typed with. Nine-key chips carry digits,
     * 26-key carries the merged pinyin; both come from local state, so this never blocks the main
     * thread on an engine round trip.
     */
    fun currentSessionCode(): String {
        NineKeyLocalCandidates.code()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return composingText.toString().replace(" ", "").trim()
    }

    /** Rewrite just the changed suffix in one serialized engine job. A virtual key
     * must never be sent on the strength of the (possibly lagging) host span alone. */
    internal suspend fun rewriteExpandedSpelling(old: String, target: String): Boolean {
        val owner = ime.inputSessionId
        val connection = ime.currentInputConnection ?: return false
        val movement = ime.directEditGeneration
        val epoch = ime.keyDispatchEpoch
        val keep = old.commonPrefixWith(target)
        if (keep.isEmpty() || old == target || target.any { it !in 'a'..'z' }) return false
        val seated = seatedRemainderText == old && PreeditLifecycle.seatedRemainderText == old
        val prefix = if (seated) partial.written else ""
        fun ownsSpan() = composingText.toString() == old && composing.start == seatedRemainderStart &&
            selection.latest.start == composing.end && selection.latest.end == composing.end
        if (seated && !ownsSpan()) return false
        fun current() = owner == ime.inputSessionId && connection === ime.currentInputConnection &&
            movement == ime.directEditGeneration && epoch == ime.keyDispatchEpoch && editorActive
        var success = false
        ime.awaitFcitxJob {
            fun matches(expected: String): Boolean {
                val panel = inputPanelCached.preedit
                val raw = panel.toString()
                return current() && (panel.cursor < 0 || panel.cursor == raw.length) &&
                    CommitRemainderPlanner.panelSpelling(raw, prefix) == expected
            }
            var code = old
            if (!matches(code)) return@awaitFcitxJob
            while (code.length > keep.length) {
                sendKey(KeySym(FcitxKeyMapping.FcitxKey_BackSpace), KeyStates.Virtual)
                code = code.dropLast(1)
                if (!matches(code)) return@awaitFcitxJob
            }
            for (ch in target.drop(keep.length)) {
                sendKey(ch)
                code += ch
                if (!matches(code)) return@awaitFcitxJob
            }
            success = true
        }
        if (!success || !current()) return false
        if (seated) {
            if (!ownsSpan()) return false
            updateComposingText(spelling(target))
            if (composingText.toString() != target) return false
            seatedRemainderText = target
            seatedRemainderKeyEpoch = epoch
            PreeditLifecycle.markSeatedRemainder(target)
        }
        return true
    }

    /**
     * The 26-key panel can contain the new spelling without a client-preedit event. Only extend
     * the host span that still belongs to the partial commit, after actual keyboard dispatch.
     */
    fun extendSeatedRemainderFromPanel(panel: FormattedText) {
        val current = seatedRemainderText
        if (!virtualKeyboard() || NineKeyLocalCandidates.preedit() != null ||
            current.isEmpty() || PreeditLifecycle.seatedRemainderText != current ||
            composingText.toString() != current || composing.start != seatedRemainderStart ||
            selection.latest.start != composing.end || selection.latest.end != composing.end
        ) return
        val raw = panel.toString()
        if (panel.cursor >= 0 && panel.cursor != raw.length) return
        val next = CommitRemainderPlanner.appendedPanelSpelling(
            current, CommitRemainderPlanner.panelSpelling(raw, partial.written) ?: return,
            ime.keyDispatchEpoch - seatedRemainderKeyEpoch,
        ) ?: return
        val text = spelling(next)
        updateComposingText(text)
        if (composingText.toString() == next) {
            seatedRemainderKeyEpoch += next.length - current.length
            seatedRemainderText = next
            PreeditLifecycle.markSeatedRemainder(next)
        }
    }

    /** Repair only the active partial selection and never reinsert a prefix into a new editor. */
    internal fun repairPartialOnset(prefix: String, panel: String, corrected: String) {
        val owner = ime.inputSessionId
        val epoch = ime.keyDispatchEpoch
        val revision = ime.directEditGeneration
        val connection = ime.currentInputConnection ?: return
        partialFlushHandler.post {
            if (owner != ime.inputSessionId || epoch != ime.keyDispatchEpoch || revision != ime.directEditGeneration ||
                connection !== ime.currentInputConnection || !ime.isInputViewShown || !editorActive ||
                partial.pending != prefix || latestPanelPreedit.trim() != panel ||
                !corrected.all { it in 'a'..'z' }) return@post
            if (flushPendingPartialText("dictionary-boundary", prefix + corrected)) {
                partial.forgetWritten()
                resyncEngineRemainder(corrected)
            }
        }
    }

    internal fun stashPendingPartialText(text: String) {
        if (text.isEmpty()) return
        partial.append(text)
        // 用户可能选完一个字就停手：停顿/失焦/切布局都要补一次落屏，不能等到下一次提交。
        partialFlushHandler.removeCallbacks(partialFlushTask)
        partialFlushHandler.postDelayed(partialFlushTask, FcitxInputMethodService.PENDING_PARTIAL_FLUSH_MS)
    }

    /**
     * 把部分提交暂存的字立即写进宿主（停顿 [FcitxInputMethodService.PENDING_PARTIAL_FLUSH_MS]、失焦、切布局）。
     *
     * 26 键选候选时引擎只推进 preedit、不发 CommitString，暂存字原先只在下一次落屏时并进
     * payload；用户只选一个字就停手时，这个字既不在输入框里、也不在下一次提交里，看起来就是
     * 「选了没反应」。这里补一次落屏：先清掉宿主上的旧 composition，写入已选字，再把引擎仍
     * 握着的剩余拼音重新落座，用户还能接着选后面的音节。
     */
    internal fun flushPendingPartialText(reason: String, panel: String = latestPanelPreedit): Boolean {
        val pending = partial.take()
        if (pending.isEmpty()) return false
        val ic = ime.currentInputConnection
        if (ic == null) {
            partial.retry(pending)
            Timber.w("partial flush skipped (%s): no input connection", reason)
            return false
        }
        val remainder = partial.remainder(panel, pending)
        val hostComposing = composing.isNotEmpty() && composingText.length > 0
        val start = if (hostComposing) composing.start else selection.current.start
        val written = runCatching {
            ic.beginBatchEdit()
            try {
                if (hostComposing) ic.setComposingText("", 1)
                ic.commitText(pending, 1)
                val afterChar = start + pending.length
                if (remainder.isEmpty()) {
                    ic.setComposingText("", 1)
                    ic.finishComposingText()
                } else {
                    ic.setComposingText(remainder, 1)
                }
                afterChar
            } finally {
                ic.endBatchEdit()
            }
        }.getOrNull()
        if (written == null) {
            partial.retry(pending)
            Timber.w("partial flush failed (%s)", reason)
            return false
        }
        composing.clear()
        if (remainder.isEmpty()) {
            composingText = FormattedText.Empty
            forgetRemainder()
            selection.predict(written)
            PreeditLifecycle.commit(listOf(pending))
            resetEnginePreedit("partial-flush-$reason")
        } else {
            composing.update(written, written + remainder.length)
            composingText = spelling(remainder)
            seatedRemainderStart = written
            seatedRemainderText = remainder
            seatedRemainderKeyEpoch = ime.keyDispatchEpoch
            PreeditLifecycle.markSeatedRemainder(remainder)
            PreeditLifecycle.onCompositionApplied(remainder)
            selection.predict(written + remainder.length)
        }
        partial.markWritten(pending, panel, remainder)
        Timber.d("partial flush reason=%s written=%d remaining=%d", reason, pending.length, remainder.length)
        return true
    }

    suspend fun backspaceRemainder(
        engine: FcitxAPI,
        owner: Long,
        connection: InputConnection,
        preedit: FormattedText,
        raw: String,
    ): Boolean {
        val uncommitted = CommitRemainderPlanner.afterLastHanzi(raw)
        // Ordinary engine-owned preedit needs neither a partial flush nor an editor rewrite.
        if (raw == uncommitted && seatedRemainderText.isEmpty()) return false
        val tail = uncommitted.filterNot(Char::isWhitespace)
        if (tail.isEmpty() || tail.any { it !in 'a'..'z' && it != '\'' } ||
            (preedit.cursor >= 0 && preedit.cursor != raw.length)
        ) return false

        val remainder = tail.dropLast(1).trimEnd('\'')
        val updated = withContext(Dispatchers.Main.immediate) {
            if (owner != ime.inputSessionId || connection !== ime.currentInputConnection) return@withContext false
            if (raw != uncommitted && partial.pending.isNotEmpty()) {
                flushPendingPartialText("backspace", raw)
            }
            if (seatedRemainderText.isEmpty() || composingText.toString() != seatedRemainderText ||
                selection.latest.start != composing.end || selection.latest.end != composing.end
            ) return@withContext false

            val text = if (remainder.isEmpty()) FormattedText.Empty else spelling(remainder)
            updateComposingText(text)
            seatedRemainderText = remainder
            seatedRemainderKeyEpoch = ime.keyDispatchEpoch
            PreeditLifecycle.markSeatedRemainder(remainder)
            if (remainder.isEmpty()) seatedRemainderStart = -1
            partial.forgetWritten()
            true
        }
        if (!updated) return false
        if (owner == ime.inputSessionId && connection === ime.currentInputConnection) {
            engine.replaceEngineRemainder(remainder)
        }
        return true
    }

    /**
     * Commit finish, one helper so no path can leave a host-side composing span behind.
     *
     * `setComposingText("")` drops the span content first because several hosts (WeChat, QQ,
     * browsers) ignore `finishComposingText` alone and keep painting the old composing text; the
     * finish call is the fallback when the host rejects the empty composing write (or the
     * connection is already gone). Both calls are best-effort: a dead connection must never break
     * the commit that already reached the editor.
     */
    fun closeHostComposition(ic: InputConnection) {
        try {
            ic.setComposingText("", 1)
        } catch (failure: Throwable) {
            Timber.w(failure, "commit: host rejected setComposingText(\"\"), finishing instead")
        }
        try {
            ic.finishComposingText()
        } catch (failure: Throwable) {
            Timber.w(failure, "commit: finishComposingText failed")
        }
        // 用户报「预览拼音有时整串不见、但候选和上字都正常」：上面两个调用清掉了宿主的
        // composing span，却没有清我们自己记录的上一次 composingText。下次键入若拼出**同一串**
        // 拼音（提交「啊」后再打 a），updateComposingText 走 spanEquals 早退分支，只挪光标、
        // 不再 setComposingText，于是编辑器里始终没有这串拼音——候选条却照常显示汉字。
        // 这里把记录一起复位，让下一次 preedit 必然走「内容变了」分支重新写进宿主。
        composing.clear()
        composingText = FormattedText.Empty
        PreeditLifecycle.onCompositionApplied("")
    }

    /**
     * 让引擎的 preedit 和宿主刚落座的剩余拼音一致。
     *
     * 部分提交只把剩余码写回了宿主（[seatRemainder]），libime 侧仍握着整串 `houxuanshuchu`：
     * 下一次按键会把新字母接在旧串后面，于是候选错位、提交后残留。这里在同一个 fcitx job 里
     * 先 Escape 丢掉整串，再把剩余码重新送进引擎——宿主 composition 不动，视觉上没有额外闪烁，
     * 引擎则从剩余码重新开始（等价于用户手打了一遍剩余拼音）。
     */
    fun resyncEngineRemainder(remainder: String) {
        if (remainder.isEmpty()) return
        // Only syllable letters may be replayed: a space or apostrophe in the seated form would be
        // read by libime as "select candidate"/separator and commit a half word into the editor,
        // and uppercase would type literal capitals. The host keeps the pretty form; the engine
        // only needs the code.
        val keys = remainder.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.lowercase()
        if (keys.isEmpty()) return
        val epoch = ime.keyDispatchEpoch
        ime.postFcitxJob {
            // 用户已经按下新键：让它接在引擎当前状态后面，绝不能用 Escape 把这一串也清掉。
            if (epoch != ime.keyDispatchEpoch) {
                Timber.d("engine remainder resync skipped: new key arrived")
                return@postFcitxJob
            }
            runCatching {
                replaceEngineRemainder(keys)
            }.onFailure { Timber.w(it, "engine remainder resync failed, length=%d", remainder.length) }
        }
    }

    /**
     * 告诉 libime 这次输入已经结束。
     *
     * 只关闭宿主的 composing span 不够：引擎自己仍保留 preedit，并会在下一帧把它重新推回来，
     * 这是所有 UI 侧守卫都拦不住的「拼音残留」根因。整词提交、隐藏键盘、结束输入都必须复位输入上下文。
     */
    fun resetEnginePreedit(reason: String, orderedClear: Boolean = false) {
        val session = ime.inputSessionId
        val epoch = ime.keyDispatchEpoch
        ime.postFcitxJob {
            // 提交/清空之后用户可能已经开始打下一句；此时 Escape+reset 会吞掉刚入队的新键。
            // A draft reset is a FIFO barrier preceding the next letters. A new key
            // must not cancel it, but a change of editor still supersedes this reset.
            val superseded = if (orderedClear) session != ime.inputSessionId else epoch != ime.keyDispatchEpoch
            if (superseded) {
                Timber.d("engine preedit reset skipped in %s: superseded", reason)
                return@postFcitxJob
            }
            runCatching {
                // reset() 会把引擎里剩余的 preedit 提交进编辑器（上游注释明确警告过），所以先发
                // Escape 取消组合、再复位上下文：顺序反了就会把 "houxuan" 直接写进输入框。
                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                reset()
            }.onFailure { Timber.w(it, "engine preedit reset failed (%s)", reason) }
        }
    }

    /**
     * Keep the still-typed pinyin composed after a partial candidate commit.
     *
     * The commit replaced the composing region with the chosen word; writing the remainder back
     * with `setComposingText(remainder, 1)` makes the host — and through its composing-text
     * notification the engine session — continue from the code that is still typed, so the next
     * candidate frame is ranked from `shuchu` instead of `houxuanshuchu`.
     *
     * The engine/panel caches are moved to the remainder in the same step
     * ([PreeditLifecycle.markSeatedRemainder] + `onCompositionApplied`), because the next
     * `InputPanelEvent` may still carry the old whole string for one frame; the seated remainder
     * is the only preedit allowed to paint until the engine answers.
     */
    fun seatRemainder(ic: InputConnection, start: Int, plan: CommitRemainderPlanner.Plan) {
        val remainder = plan.remainder
        val applied = runCatching { ic.setComposingText(remainder, 1) }.getOrDefault(false)
        if (!applied) {
            Timber.w("commit: host rejected remainder setComposingText")
            closeHostComposition(ic)
            return
        }
        recordSeatedSpelling(start, remainder)
        Timber.i("commit: re-seated remainder reason=%s", plan.reason)
    }

    fun recordSeatedSpelling(start: Int, remainder: String) {
        val end = start + remainder.length
        composing.update(start, end)
        // 自证信息：下一次提交的 composition 若是这串 remainder，替换起点以这里为准。
        seatedRemainderStart = start
        seatedRemainderText = remainder
        seatedRemainderKeyEpoch = ime.keyDispatchEpoch
        composingText = spelling(remainder)
        selection.predict(end)
        PreeditLifecycle.markSeatedRemainder(remainder)
        PreeditLifecycle.onCompositionApplied(remainder)
        PreeditTrace.previewShown(remainder)
    }

    // because setComposingText(text, cursor) can only put cursor at end of composing,
    // sometimes onUpdateSelection would receive event with wrong cursor position.
    // those events need to be filtered.
    // because of https://android.googlesource.com/platform/frameworks/base.git/+/refs/tags/android-11.0.0_r45/core/java/android/view/inputmethod/BaseInputConnection.java#851
    // it's not possible to set cursor inside composing text
    /** G28：组合文本样式策略（默认 FULL，保持既有观感）。 */
    private fun composingMode(): ComposingStyle.Mode = ComposingStyle.mode(
        AppPrefs.getInstance().internal.composingHostStyle.getValue()
    )

    fun showEnglishPrefix(word: String) = updateComposingText(spelling(word))

    fun updateComposingText(rawText: FormattedText) {
        val text = normalizeComposingText(rawText)
        val ic = ime.currentInputConnection ?: return
        val lastSelection = selection.latest
        // InputConnection exposes no composing-span accessor (only Editable does), so the host
        // side gate relies on PreeditLifecycle generation invalidation plus the echo guard.
        ic.beginBatchEdit()
        if (text.isNotEmpty() && commitPreeditGuard.shouldIgnore(text.toString())) {
            // Task A: after a partial commit the engine keeps sending the whole old composition for
            // a frame while the host already composes the remainder we re-seated. Dropping the
            // stale frame must not tear that remainder down again.
            val seated = PreeditLifecycle.seatedRemainderText
            if (seated.isNotEmpty()) {
                ic.endBatchEdit()
                return
            }
            // A candidate commit already replaced the composition; this InputPanelEvent is stale.
            // Clear whatever the host still shows as composing text so the typed letters cannot
            // linger in the editor (and be committed a second time later).
            composing.clear()
            composingText = FormattedText.Empty
            // P0-1: the keyboard preview above the strip is fed from NineKeyLocalCandidates and is
            // not repainted by an empty preedit event, so clear it here as well. Otherwise the
            // committed pinyin (`nibushi`) keeps sitting above the candidates after上屏.
            NineKeyLocalCandidates.setPreedit(null)
            NineKeyLocalCandidates.setSegmentationPreview(null)
            closeHostComposition(ic)
            ic.endBatchEdit()
            return
        }
        if (composingText.spanEquals(text)) {
            // composing text content is up-to-date
            // update cursor only when it's not empty AND cursor position is valid
            if (text.length > 0 && text.cursor >= 0) {
                val p = text.cursor + composing.start
                if (p != lastSelection.start) {
                    Timber.d("updateComposingText: set Android selection ($p, $p)")
                    ic.setSelection(p, p)
                    selection.predict(p)
                }
            }
        } else {
            // composing text content changed
            Timber.d("updateComposingText: lastSelection=$lastSelection")
            if (text.isEmpty()) {
                if (composing.isEmpty()) {
                    // do not reset saved selection range when incoming composing
                    // and saved composing range are both empty:
                    // composing.start is invalid when it's empty.
                    selection.predict(lastSelection.start)
                } else {
                    // clear composing text, put cursor at start of original composing
                    selection.predict(composing.start)
                    composing.clear()
                }
                ic.setComposingText("", 1)
            } else {
                val start = if (composing.isEmpty()) lastSelection.start else composing.start
                composing.update(start, start + text.length)
                // skip cursor reposition when:
                // - preedit cursor is at the end
                // - cursor position is invalid
                if (text.cursor == text.length || text.cursor < 0) {
                    selection.predict(composing.end)
                    ic.setComposingText(ComposingSpanApplier.apply(text, composingMode(), highlightColor), 1)
                } else {
                    val p = text.cursor + composing.start
                    selection.predict(p)
                    ic.setComposingText(ComposingSpanApplier.apply(text, composingMode(), highlightColor), 1)
                    ic.setSelection(p, p)
                }
            }
            Timber.d("updateComposingText: length=%d", text.length)
        }
        composingText = text
        // Publish the composition the strip is allowed to paint. Empty closes the gate hard, so
        // the next stale panel/client event cannot repaint the letters that were just cleared.
        PreeditLifecycle.onCompositionApplied(text.toString())
        // P0-1: the letters above the strip are what the user reports as "residue"; log them so a
        // post-commit PREVIEW with the same pinyin proves the guard did not swallow the echo.
        PreeditTrace.previewShown(text.toString())
        ic.endBatchEdit()
    }

    /**
     * Client-side compositions must not keep libime's syllable separators for short runs:
     * "t b" would otherwise be visible to the editor and later committed verbatim. Only
     * pinyin-like 1-2 letter segments are collapsed; real English phrases and nine-key local
     * preedit are left untouched.
     */
    private fun normalizeComposingText(text: FormattedText): FormattedText {
        if (NineKeyLocalCandidates.preedit() != null) return text
        val raw = text.toString()
        if (raw.isEmpty() || raw.length < 3) return text
        val (merged, mergedCursor) =
            LatinPreeditNormalizer.mergeCompositionWithCursor(raw, text.cursor)
        if (merged == raw && mergedCursor == text.cursor) return text
        return spelling(merged, mergedCursor)
    }

    /**
     * Finish composing text and leave cursor position as-is.
     * Also updates internal composing state of [FcitxInputMethodService].
     */
    fun finishComposing() {
        val ic = ime.currentInputConnection ?: return
        if (composing.isEmpty() && composingText.isEmpty()) return
        composing.clear()
        composingText = FormattedText.Empty
        ic.finishComposingText()
        PreeditLifecycle.onCompositionClosed()
    }
}

internal suspend fun FcitxAPI.replaceEngineRemainder(keys: String) {
    sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
    for (ch in keys) sendKey(ch)
}
