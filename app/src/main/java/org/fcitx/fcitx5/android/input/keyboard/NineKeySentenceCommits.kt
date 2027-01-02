/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyPrefixChoices
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.input.deleteAroundCursor
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.fcitx.fcitx5.android.input.preedit.NineKeySyllableReselect
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.utils.MainThreadBudget
import timber.log.Timber

/** One commit gate and reselect history per keyboard, including the expanded window. */
internal class NineKeySentenceCommits(
    private val keyboard: NineKeySentenceKeyboard,
    private val session: NineKeySessionBuffer,
    private val column: NineKeySplitColumn,
    private val readings: NineKeyCandidateReadings,
) {
    private val context get() = keyboard.context
    private val digitBuffer get() = session.digits

    private companion object {
        const val RESELECT_MAX_SECTIONS = 32
        const val MAX_SKIPS_PER_COMMIT = 3
    }

    private val commits = NineKeyCommitPipeline()
    private val committedSections = ArrayList<NineKeySyllableReselect.Section>(8)

    fun clearHistory() = committedSections.clear()

    /** G: the `6/6` counter - commit the whole run literally and clear it. */
    fun commitWholeRun() {
        val raw = digitBuffer
        if (raw.isEmpty()) return
        val letters = mixedLetters(column.segmentations)
            ?: fallbackInitials(raw).replace(" ", "").ifEmpty { raw }
        val request = commits.request(
            letters,
            raw,
            NineKeyCommitPipeline.Source.LOCAL_CHIP,
        ) ?: return
        commits.dispatch(request) {
            // 整串上屏也是一「段」：长按时能回到它重新切分。
            rememberCommittedSection(raw, letters)
            keyboard.clearLocalState("commit-all")
            keyboard.imeService()?.commitDirectText(letters) ?: keyboard.commitAction(KeyAction.CommitAction(letters))
            NineKeyPerf.markCommit()
            DebugBus.record(
                DebugBus.Level.INFO,
                "ninekey.commit",
                "text=${letters.take(24)} len=${letters.length} raw=${raw.length}",
            )
            session.lastCommittedWord = letters
        }
    }

    /**
     * E3：这次提交该记哪些「跳过」。
     *
     * 候选条是按排名渲染的，所以「排在所选词之前」= 用户看见过、却没有选它。只取紧邻的前
     * [MAX_SKIPS_PER_COMMIT] 个：再靠后的候选用户多半根本没扫到，记下来只是噪声。emoji、
     * 格式 chip、兜底标签不是可学习的词，按字符集（汉字/拉丁字母）过滤掉。
     */
    private fun passedOverCandidates(text: String): List<String> {
        val published = NineKeyLocalCandidates.texts()
        val index = published.indexOf(text)
        if (index <= 0) return emptyList()
        return published.asSequence()
            .take(index)
            .filter { word ->
                word != text && word.any { ch ->
                    ch in '\u4e00'..'\u9fff' || ch in 'a'..'z' || ch in 'A'..'Z'
                }
            }
            .take(MAX_SKIPS_PER_COMMIT)
            .toList()
    }

    /** Commit a local chip: remember the choice for ranking, drop the run and send the text. */
    fun commitLocalCandidate(
        buffer: String, text: String, shortcut: Boolean = false,
        correction: AdaptiveCorrection.Hit? = null
    ) {
        // 清单 3：format chips carry their own commit text (phone keeps digits, date keeps dashes).
        val formatText = keyboard.candidates.formatCommit[text]
        if (formatText != null) {
            keyboard.clearLocalState("format")
            keyboard.imeService()?.commitDirectText(formatText) ?: keyboard.commitAction(KeyAction.CommitAction(formatText))
            return
        }
        // 任务 3：兜底候选把字母串原样上屏，不走引擎候选路径。
        val literal = NineKeyLocalCandidates.literalFallbackText()
        if (literal != null && text == NineKeyLocalCandidates.literalFallbackLabel()) {
            val request = commits.request(literal, buffer, NineKeyCommitPipeline.Source.LOCAL_CHIP)
                ?: return
            val accepted = commits.dispatch(request) {
                val commitStart = System.nanoTime()
                keyboard.clearLocalState("literal")
                keyboard.imeService()?.commitDirectText(literal)
                    ?: keyboard.commitAction(KeyAction.LocalCandidateAction(literal))
                MainThreadBudget.record("ninekey-commit", System.nanoTime() - commitStart)
                session.lastCommittedWord = literal
            }
            if (!accepted) return
            NineKeyPerf.markCommit()
            return
        }
        // 二.9：分段候选优先——点「第 N 段」的候选只上屏这一段，剩下的数字继续留在 preedit。
        // 标签过期（串已经变长/变短）时 resolve 返回 null，落到下面的普通上屏路径；
        // 闭包捕获的 buffer 也可能已经不是当前这一轮，先比一次再解析。
        if (buffer == digitBuffer) {
            val segmentChip = NineKeyLocalCandidates.segmentChipAt(text, buffer)
            if (segmentChip != null) {
                commitSegment(buffer, text, segmentChip)
                return
            }
        }
        // #1: a chip whose label no longer exists in the current list (reorder/publish race)
        // must still put its text on screen instead of dropping the tap.
        val known = text == NineKeyLocalCandidates.placeholder() ||
            text in NineKeyLocalCandidates.expandedTexts()
        if (!known) {
            keyboard.clearLocalState("stale-chip")
            keyboard.imeService()?.commitDirectText(text) ?: keyboard.commitAction(KeyAction.CommitAction(text))
            return
        }
        // G216: one request object for every source; a rapid second tap is refused by the gate.
        val request = commits.request(text, buffer, NineKeyCommitPipeline.Source.LOCAL_CHIP) ?: return
        // #67: keep the digits the committed word did not consume, so a 4-digit run can commit a
        // 2-syllable word and keep resolving the rest instead of dropping the whole buffer.
        // 用户反馈 ①：旧实现只看「当前整串切分」，当这条切分不是用户点的那个词时会算出 0 位，
        // 于是 preedit 不变、候选条继续显示上一轮——现在先按词自己的读音算消耗。
        val consumed = if (shortcut) buffer.length else NineKeyCommitSpan.consumed(
            buffer, text, digitBuffer, session.pickedReading, session.pickedInitials, readings::initialsOfWord, readings::readingDigits
        ) {
            column.current?.let {
                NineKeyCandidateRules.encodeDigits(it.syllables.joinToString(""))
            }
        }
        val remaining = buffer.drop(consumed)

        commitChoice(request, buffer.take(consumed), remaining, correction)
    }

    /**
     * 二.9：上屏「某一段」的候选。
     *
     * 与普通候选上屏只差「消耗多少数字」：普通候选按词自己的读音推算，段候选直接用它记录的边界，
     * 所以 `5468426842674` 点「今天」之后 `426842674` 仍留在 preedit 里，候选条立刻换成「天气」
     * 那一段的候选（[keyboard.publishLocalCandidates] 用剩余数字重算，不复用上一轮的列表）。
     */
    private fun commitSegment(
        buffer: String,
        text: String,
        chip: NineKeySegmentedCandidates.Chip,
    ) {
        val request = commits.request(text, buffer, NineKeyCommitPipeline.Source.LOCAL_CHIP)
            ?: return
        val remaining = chip.remainingDigits
        val suffix = NineKeyPrefixChoices.suffix(buffer, NineKeyLocalCandidates.preedit(), chip)
        val leader = NineKeyLocalCandidates.texts().firstOrNull()
        val continuation = if (suffix == null && leader != null && leader.startsWith(text)) {
            NineKeyPrefixChoices.continuation(buffer, leader,
                CommonReadings.current.previewSpelling(leader, buffer), chip)
        } else null

        commitChoice(request, chip.consumedDigits, remaining, segment = true, suffix = suffix, continuation = continuation)
    }

    /** Both routes snapshot learning before clearing the strip and learn only after dispatch.
     * A segment has an explicit tail. Only that route bypasses ordinary key handling for it.
     */
    private fun commitChoice(
        request: NineKeyCommitPipeline.CommitRequest,
        consumed: String,
        remaining: String,
        correction: AdaptiveCorrection.Hit? = null,
        segment: Boolean = false,
        suffix: String? = null,
        continuation: NineKeyPrefixChoices.Continuation? = null,
    ) {
        val text = request.text
        val buffer = request.code
        val emptied = remaining.isEmpty()
        val choice = NineKeySelection.capture(text, consumed)
        NineKeyLocalCandidates.rememberCommitLetters(NineKeyLocalCandidates.preedit())
        val passedOver = if (segment) emptyList() else passedOverCandidates(text)
        val learningSession = keyboard.currentLearningSession()
        val accepted = commits.dispatch(request) {
            val commitStart = System.nanoTime()
            val output = NineKeyScript.output(context, text)
            // History tracks the literal editor suffix. Learning uses the verified spelling.
            rememberCommittedSection(if (segment) buffer.dropLast(remaining.length) else consumed, output)
            if (emptied) {
                keyboard.clearLocalState(if (segment) "segment-commit" else "commit")
            } else {
                session.mirror(remaining)
                column.selected = 0
                if (segment) {
                    session.pickedSegmentation = null
                    session.pickedInitials = null
                    session.pickedReading = null
                    session.localSyllableOverride = suffix?.let { listOf(it) }
                    session.continuation = continuation
                    session.sideReading = null
                }
            }
            keyboard.dispatchLocalCandidate(output, if (segment) remaining else "")
            MainThreadBudget.record("ninekey-commit", System.nanoTime() - commitStart)
            if (learningSession != null && learningSession == keyboard.currentLearningSession()) {
                if (correction != null) AdaptiveCorrection.learn(context, buffer, correction)
                else choice.record(context, if (emptied) passedOver else emptyList())
            }
            session.lastCommittedWord = text
        }
        if (!accepted) return
        NineKeyPerf.markCommit()
        keyboard.candidates.invalidateCandidateMemo()
        if (!emptied) keyboard.publishLocalCandidates()
    }

    /** 记一段已上屏的文字；超过上限就丢最早的一段（老的已经退到屏幕外面了）。 */
    fun rememberCommittedSection(digits: String, text: String) {
        if (text.isEmpty()) return
        if (committedSections.size >= RESELECT_MAX_SECTIONS) {
            committedSections.removeAt(0)
        }
        committedSections += NineKeySyllableReselect.Section(
            digits = if (digits.all { it in '2'..'9' }) digits else "",
            text = text,
        )
    }

    /**
     * 逐音节回选：长按左列时把「回到第 N 音节」发布成候选条。
     *
     * 为什么走候选条而不是弹窗：候选条就是用户正在看的那一排，点一格等于一次普通候选上屏，
     * 不需要额外的窗口层级（输入法窗口里开 AlertDialog 在部分机型上没有主题，直接崩）。
     *
     * 降级：会话已清空 / 没有分段计划 / 只有一段时，回选没有意义，退化成一次普通删除，
     * 绝不抛异常 —— 长按期间会话可能已经被上屏或切输入框清掉。
     */
    fun openSyllableReselectMenu(): Boolean {
        val targets = NineKeySyllableReselect.menuTargets(committedSections)
        if (targets.isEmpty()) {
            // 正在打字（还有未上屏的数字）时长按不该删字：那会打断用户正在打的这一句。
            // 仍然返回 true 吃掉这次长按，避免按钮松手时又触发一次普通点击（打出一个标点）。
            if (!session.isEmpty) {
                Timber.d(
                    "ninekey reselect: no history while composing (%d digits), ignore long-press",
                    session.digits.length
                )
                return true
            }
            Timber.d(
                "ninekey reselect: no history (%d sections), falling back to delete",
                committedSections.size
            )
            if (keyboard.imeService()?.deleteWordBeforeCursor() == true) return true
            return keyboard.imeService()?.deleteSentenceBeforeCursor() == true
        }
        val labels = targets.map { NineKeySyllableReselect.label(it) }
        NineKeyLocalCandidates.update(labels) { label -> onReselectMenuPick(label) }
        return true
    }

    private fun onReselectMenuPick(label: String) {
        val target = NineKeySyllableReselect.targetOf(label)
        if (target == null) {
            // 候选条上混进了普通词：按一次普通重绘把它换回当前码的候选。
            keyboard.publishLocalCandidates()
            return
        }
        reselectTo(target)
    }

    /**
     * 回到第 [target] 段：删掉它之后已上屏的文字，把这段及之后的数字码塞回 preedit 重选。
     *
     * 删除用 `deleteSurroundingTextInCodePoints`（emoji 按 1 个算），和退格分级删除走同一个
     * 编辑器路径；删完再 `keyboard.publishLocalCandidates()`，候选条立刻变成第 [target] 段那一轮的候选。
     */
    private fun reselectTo(target: Int): Boolean {
        val result = NineKeySyllableReselect.reselect(committedSections, target)
        if (result.degraded) {
            Timber.d("ninekey reselect: degraded target=%d reason=%s", target, result.reason)
            return false
        }
        if (result.dropCount <= 0) return false
        val ic = keyboard.imeService()?.currentInputConnection ?: return false
        // 安全闸：光标前必须真的躺着我们要删的那段文字。
        // 中间如果插过标点、英文、预测词（都不记进段表），按段表去删就会删错用户内容，
        // 宁可降级成「什么都没发生」也不删错。
        val before = runCatching { ic.getTextBeforeCursor(result.droppedText.length, 0) }
            .getOrNull()?.toString()
        if (before != result.droppedText) {
            Timber.d(
                "ninekey reselect: history mismatch, skip (expectedLength=%d beforeLength=%d)",
                result.droppedText.length,
                before?.length ?: 0
            )
            return false
        }
        val deleted = runCatching {
            // 先把引擎这边残留的 composing 关掉，再删已上屏的文字：否则删除会被当成
            // 「在 composing 里退格」，删掉的是 preedit 而不是用户要回选的那几个字。
            ic.setComposingText("", 1)
            ic.finishComposingText()
            ic.deleteAroundCursor(result.dropCount, 0, result.droppedText)
        }.onFailure { failure ->
            Timber.w(
                failure,
                "ninekey reselect: delete failed target=%d drop=%d",
                target,
                result.dropCount
            )
        }.getOrDefault(false)
        if (!deleted) return false
        PreeditLifecycle.onSelectionChanged()
        while (committedSections.size > result.keptSections) {
            committedSections.removeAt(committedSections.lastIndex)
        }
        session.mirror(result.remainingDigits)
        session.pickedSegmentation = null
        column.selected = 0
        session.selectedLetter = null
        session.pickedInitials = null
        session.pickedReading = null
        NineKeyLocalCandidates.setSegmentationPreview(null)
        // 同一帧重查：剩余数字已经回到 buffer，候选条必须立刻换成第 N 段的候选。
        keyboard.publishLocalCandidates()
        Timber.d(
            "ninekey reselect: target=%d keptSegments=%d droppedSegments=%d remainingLength=%d",
            result.targetSection,
            result.keptSections,
            result.droppedSections,
            result.remainingDigits.length
        )
        return true
    }
}
