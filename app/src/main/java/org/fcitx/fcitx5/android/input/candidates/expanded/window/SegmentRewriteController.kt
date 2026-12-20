/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import org.fcitx.fcitx5.android.input.preedit.PreeditSegmentController
import org.fcitx.fcitx5.android.input.preedit.PreeditSegmentEditor
import org.fcitx.fcitx5.android.input.preedit.SyllableAlternatives
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import android.os.SystemClock
import androidx.lifecycle.lifecycleScope
import androidx.paging.PagingData
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import timber.log.Timber
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.input.candidates.expanded.FocusedOptions
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.PagingCandidateViewAdapter
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must
import org.fcitx.fcitx5.android.input.FcitxInputMethodService

internal class SegmentRewriteController(private val host: Host) {
    interface Host {
        val service: FcitxInputMethodService
        val adapter: PagingCandidateViewAdapter
        val candidatesSubmitJob: Job?
        val candidateLayout: ExpandedCandidateLayout
        val attached: Boolean
        val horizontalCandidate: HorizontalCandidateComponent
        val windowManager: InputWindowManager
        fun updateEmptyState()
        fun restartPaging(offset: Int, query: String?, shown: Set<String>)
    }

    val segmentController = PreeditSegmentController()
    /** Focused reading for the 26-key syllable editor. */
    var segmentQuery: String? = null
    var tappedSegment: Int? = null
    var focusedEdits: List<FocusedOptions.Edit> = emptyList()
    var segmentPreedit: String = ""

    /**
     * D-07：composing 的版本号。每次 preedit 文本变化 +1；改段点击时拿它和发起时的版本比对，
     * 不一致就丢弃这次改段（会话也可能在中间换掉，所以还要比 `service.inputSessionId`）。
     */
    var compositionRevision = 0L
    private var lastSegmentPreedit = ""

    /**
     * M-34：左列渲染时的那一份编辑快照。点击时必须逐项核对，任何一项变化都丢弃：
     * session / composition revision / layout（26 键引擎路径）/ 焦点段与读音。
     */
    private data class SegmentEditSnapshot(
        val session: Long,
        val revision: Long,
        val layout: String,
        val preedit: String,
        val segments: List<IntRange>,
        val focusedIndex: Int,
        val reading: String,
        val alternatives: List<String>,
    )

    @Volatile
    private var segmentEditSnapshot: SegmentEditSnapshot? = null

    /**
     * M-34：改段从「删旧组合 + 重放新串」变成异步队列操作；期间冻结展开窗的中间帧，
     * 只在引擎确认新串后一次性刷新表头/左列/网格（横栏与宿主由引擎自己刷新）。
     */
    @Volatile
    internal var segmentRewriteInFlight = false
        private set
    private var segmentRewriteJob: Job? = null
    private var collapseAfterRewrite = false

    // Explicit collapse stays in the same editor. Let the queued delete/replay finish
    // before detaching, or the engine would keep a truncated spelling.
    internal fun deferCollapseDuringRewrite(): Boolean {
        if (!host.attached || !segmentRewriteInFlight) return false
        collapseAfterRewrite = true
        return true
    }

    fun collapseToKeyboard() {
        if (!host.attached || deferCollapseDuringRewrite()) return
        runCatching { host.windowManager.attachWindow(KeyboardWindow) }
            .onFailure { Timber.w(it, "collapse expanded candidates failed") }
    }

    private var headerGeneration = 0L

    private fun bumpCompositionRevision(preedit: String) {
        if (preedit == lastSegmentPreedit) return
        tappedSegment = null
        lastSegmentPreedit = preedit
        compositionRevision++
    }

    private fun clearSegmentEdit() {
        segmentEditSnapshot = null
        host.candidateLayout.hideSyllableAlternatives()
    }

    /** 26 键引擎改段只允许在真正的 26 键布局上执行；切到九键就作废。 */
    fun currentLayoutKey(): String =
        if (AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()) LAYOUT_NINE_KEY else LAYOUT_26_KEY

    /**
     * v5.1 A3: draw the preedit as clickable syllable chips in the expanded window header. Only
     * runs for the 26-key engine path (nine-key local chips own their own segment header).
     */
    fun updateSegmentHeader(preedit: String?, nineKeyLocal: Boolean) {
        val text = preedit.orEmpty()
        // An offset-only emission can carry a blank snapshot preedit; keep the last composition
        // instead of tearing the header down on every frame.
        if (text.isBlank()) return
        if (nineKeyLocal) {
            segmentQuery = null
            segmentPreedit = ""
            host.candidateLayout.hideHeader()
            clearSegmentEdit()
            segmentController.update("")
            return
        }
        bumpCompositionRevision(text)
        // M-34：改段期间引擎会连续发出去字/补字的中间 preedit；此时不能把表头、左列和网格
        // 逐帧改成半成品，否则用户会看到闪烁的中间段。等引擎确认新串后一次性发布。
        if (segmentRewriteInFlight) {
            Timber.d("expanded-segment intermediate preedit skipped: %s", text)
            return
        }
        segmentController.updateGrid(text)
        val segments = segmentController.segments
        if (segments.size < 2) {
            segmentQuery = null
            segmentPreedit = ""
            host.candidateLayout.hideHeader()
            clearSegmentEdit()
            return
        }
        renderSegmentHeader(text)
    }

    private fun renderSegmentHeader(preedit: String) {
        val segments = segmentController.segments
        if (segments.size < 2) {
            host.candidateLayout.hideHeader()
            clearSegmentEdit()
            if (segmentQuery != null) {
                segmentQuery = null
                segmentPreedit = ""
                reopenWithQuery(null)
            }
            return
        }
        val generation = ++headerGeneration
        val session = host.service.inputSessionId
        val revision = compositionRevision
        val layout = currentLayoutKey()
        host.candidateLayout.showSegments(preedit, segments, segmentController.focusedIndex) { index ->
            if (!host.attached || generation != headerGeneration || segmentRewriteInFlight ||
                session != host.service.inputSessionId || revision != compositionRevision ||
                layout != currentLayoutKey() || host.service.currentPreeditCode.lettersOnly() != preedit
            ) return@showSegments
            if (segmentController.select(index)) {
                tappedSegment = index
                // Also refresh an already focused syllable or the second k of kbky.
                segmentQuery = null
                renderSegmentHeader(preedit)
            }
        }
        val focused = segments.getOrNull(segmentController.focusedIndex) ?: return
        val reading = preedit.substring(focused.first, focused.last + 1)
        renderSyllableAlternatives(preedit, segments, reading)
        if (reading != segmentQuery || preedit != segmentPreedit) {
            segmentPreedit = preedit
            val changed = reading != segmentQuery
            segmentQuery = reading
            if (changed) reopenWithQuery(reading)
        }
    }

    /**
     * D-07：左列 = 当前音节 + 同声母的替代音节。点一项 → [replaceFocusedSyllable]，
     * 真的把焦点段的拼音串换掉（不提交、不上屏）。
     */
    private fun renderSyllableAlternatives(
        preedit: String,
        segments: List<IntRange>,
        reading: String,
    ) {
        val alternatives = SyllableAlternatives.forReading(reading)
        // 改段只支持纯拼音组合；混合数字/符号的 preedit 没有可靠的目标段，宁可隐藏左列。
        if (alternatives.isEmpty() || !preedit.all { it in 'a'..'z' || it in 'A'..'Z' }) {
            clearSegmentEdit()
            return
        }
        val layout = currentLayoutKey()
        // 九键本地会话不经过左列改段；没有真实 26 键引擎快照时不要留可点的旧快照。
        if (layout != LAYOUT_26_KEY) {
            clearSegmentEdit()
            return
        }
        val snapshot = SegmentEditSnapshot(
            session = host.service.inputSessionId,
            revision = compositionRevision,
            layout = layout,
            preedit = preedit,
            segments = segments,
            focusedIndex = segmentController.focusedIndex,
            reading = reading,
            alternatives = alternatives,
        )
        segmentEditSnapshot = snapshot
        host.candidateLayout.showSyllableAlternatives(alternatives, alternatives.first()) { picked ->
            if (segmentEditSnapshot === snapshot) replaceFocusedSyllable(picked)
        }
    }

    /**
     * M-34：左列点了一个替代音节。
     *
     * 点击时逐项复核快照：session、composition revision、layout（必须仍是 26 键引擎路径）、
     * 焦点段与读音、备选是否属于当前列。全部匹配才算一次合法改段。
     *
     * 真正执行走 [applySegmentRewrite] 的协程队列：引擎键事件是异步排队的，必须逐键等待
     * 处理并按 preedit 前缀核对，绝不能凭主线程里的旧 composing 连续发 DEL 误删正文。
     * 只替换焦点段，前缀与相邻音节保持原串；成功后才一次性刷新表头/左列/网格。
     */
    private fun replaceFocusedSyllable(picked: String) {
        val snapshot = segmentEditSnapshot
        if (snapshot == null) {
            Timber.d("expanded-segment rewrite dropped: no snapshot")
            return
        }
        if (segmentRewriteInFlight) {
            Timber.d("expanded-segment rewrite dropped: another rewrite in flight")
            return
        }
        if (!host.attached) {
            Timber.d("expanded-segment rewrite dropped: window detached")
            return
        }
        val liveSession = host.service.inputSessionId
        val liveComposition = host.service.appliedHostComposition()
        val liveEngineCode = host.service.currentPreeditCode
        val liveLayout = currentLayoutKey()
        if (snapshot.session != liveSession || snapshot.revision != compositionRevision) {
            Timber.d(
                "expanded-segment rewrite dropped: session=%d/%d revision=%d/%d",
                snapshot.session, liveSession, snapshot.revision, compositionRevision,
            )
            return
        }
        if (snapshot.layout != LAYOUT_26_KEY || liveLayout != LAYOUT_26_KEY) {
            Timber.d(
                "expanded-segment rewrite dropped: layout=%s/%s/%s",
                snapshot.layout, liveLayout, LAYOUT_26_KEY,
            )
            return
        }
        // 有些宿主（含本仓库夹具/部分 WebView）不接收 client composing；权威来源是引擎 preedit。
        // 宿主若确实有 composing，则必须与快照一致；为 null 时只信引擎与横栏。
        if (liveEngineCode.lettersOnly() != snapshot.preedit ||
            (liveComposition != null && liveComposition.lettersOnly() != snapshot.preedit)
        ) {
            Timber.d(
                "expanded-segment rewrite dropped: engine=%s host=%s snapshot=%s",
                liveEngineCode, liveComposition, snapshot.preedit,
            )
            return
        }
        val focused = snapshot.segments.getOrNull(snapshot.focusedIndex)
        if (focused == null || focused.first < 0 || focused.last >= snapshot.preedit.length) {
            Timber.d(
                "expanded-segment rewrite dropped: focus=%d segs=%s",
                snapshot.focusedIndex, snapshot.segments,
            )
            return
        }
        val liveReading = snapshot.preedit.substring(focused.first, focused.last + 1)
        val recomputed = PreeditSegmentEditor.splitWithDictionary(snapshot.preedit)
        if (snapshot.reading != liveReading ||
            recomputed.getOrNull(snapshot.focusedIndex) != focused ||
            segmentController.focusedIndex != snapshot.focusedIndex ||
            segmentController.segments.getOrNull(snapshot.focusedIndex) != focused ||
            picked !in snapshot.alternatives
        ) {
            Timber.d(
                "expanded-segment rewrite dropped: focus=%d/%d reading=%s/%s picked=%s segs=%s",
                snapshot.focusedIndex, segmentController.focusedIndex,
                snapshot.reading, liveReading, picked, recomputed,
            )
            return
        }
        if (picked.equals(liveReading, ignoreCase = true)) {
            Timber.d("expanded-segment rewrite skipped: already %s", picked)
            return
        }
        val replacement = PreeditSegmentEditor.replace(
            snapshot.preedit, snapshot.segments, snapshot.focusedIndex, picked
        )
        if (replacement == null) {
            Timber.d(
                "expanded-segment rewrite rejected: picked=%s focus=%d segs=%s",
                picked, snapshot.focusedIndex, snapshot.segments,
            )
            return
        }
        // 机械核对：替换结果只能是「原前缀 + 新焦点段 + 原后缀」，相邻音节与已提交前缀不参与改写。
        val prefix = snapshot.preedit.substring(0, focused.first)
        val suffix = snapshot.preedit.substring(focused.last + 1)
        if (replacement.preedit != prefix + picked + suffix) {
            Timber.d(
                "expanded-segment rewrite rejected: neighbors changed old=%s new=%s focus=%s",
                snapshot.preedit, replacement.preedit, focused,
            )
            return
        }
        val connection = host.service.currentInputConnection ?: return
        segmentRewriteInFlight = true
        compositionRevision++
        val startedAt = SystemClock.uptimeMillis()
        // Bound the operation itself. Releasing only the drawing gate on a timer
        // would mix an intermediate strip with the old grid on a slow device.
        val observer = host.candidateLayout.viewTreeObserver
        val frame = android.view.ViewTreeObserver.OnPreDrawListener {
            !segmentRewriteInFlight
        }
        segmentRewriteJob = host.service.lifecycleScope.launch {
            observer.addOnPreDrawListener(frame)
            try {
                val finished = withTimeoutOrNull(REWRITE_TIMEOUT_MS) {
                    applySegmentRewrite(snapshot, replacement, focused, startedAt, connection)
                }
                if (finished == null && host.attached && segmentRewriteInFlight) {
                    abortSegmentRewrite("operation timed out")
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                Timber.w(error, "expanded-segment rewrite crashed")
                if (segmentRewriteInFlight) abortSegmentRewrite("exception")
            } finally {
                if (observer.isAlive) observer.removeOnPreDrawListener(frame)
                else host.candidateLayout.viewTreeObserver.removeOnPreDrawListener(frame)
                host.candidateLayout.invalidate()
            }
        }
    }

    /** Publish only after the queued engine edit, host span and strip agree. */
    private suspend fun applySegmentRewrite(
        snapshot: SegmentEditSnapshot,
        replacement: PreeditSegmentEditor.Replacement,
        focused: IntRange,
        startedAt: Long,
        connection: android.view.inputmethod.InputConnection,
    ) {
        val old = snapshot.preedit
        if (old.isEmpty() || !old.all { it in 'a'..'z' || it in 'A'..'Z' } ||
            !replacement.preedit.all { it in 'a'..'z' || it in 'A'..'Z' }
        ) {
            abortSegmentRewrite("non-letter old=$old new=${replacement.preedit}")
            return
        }
        fun stillCurrent(stage: String): Boolean {
            if (!host.attached) return false
            if (segmentEditSnapshot !== snapshot || connection !== host.service.currentInputConnection ||
                segmentController.focusedIndex != snapshot.focusedIndex
            ) {
                abortSegmentRewrite("$stage: editor or focus changed")
                return false
            }
            if (host.service.inputSessionId != snapshot.session) {
                abortSegmentRewrite("$stage: session changed")
                return false
            }
            if (currentLayoutKey() != LAYOUT_26_KEY) {
                abortSegmentRewrite("$stage: layout changed")
                return false
            }
            return true
        }

        if (!stillCurrent("start")) return
        if (!host.service.rewriteExpandedSpelling(old, replacement.preedit)) {
            abortSegmentRewrite("engine spelling or editor changed")
            return
        }
        if (!stillCurrent("replay")) return
        val confirmed = withTimeoutOrNull(REWRITE_CONFIRM_TIMEOUT_MS) {
            var ok = false
            while (!ok) {
                if (!host.attached || host.service.inputSessionId != snapshot.session ||
                    currentLayoutKey() != LAYOUT_26_KEY
                ) {
                    return@withTimeoutOrNull false
                }
                val editorText = host.service.appliedHostComposition()?.lettersOnly()
                val engineCode = host.service.currentPreeditCode.lettersOnly()
                val stripCode = host.horizontalCandidate.snapshot().preedit.lettersOnly()
                if ((editorText == null || editorText == replacement.preedit) &&
                    engineCode == replacement.preedit &&
                    stripCode == replacement.preedit
                ) {
                    ok = true
                } else {
                    delay(8L)
                }
            }
            true
        } ?: false
        if (!stillCurrent("confirm")) return
        if (!confirmed) {
            abortSegmentRewrite(
                "confirm timeout host=${host.service.appliedHostComposition()}" +
                    " engine=${host.service.currentPreeditCode}" +
                    " strip=${host.horizontalCandidate.snapshot().preedit}"
            )
            return
        }
        // Drain the previous generation before waiting for the replacement page.
        host.candidatesSubmitJob?.cancel()
        host.adapter.submitData(PagingData.empty())
        if (!stillCurrent("refresh")) return
        publishSegmentRewrite(snapshot, replacement, focused, startedAt, connection)
    }

    /**
     * 四个面（顶层 preedit 分段、左列、横栏、网格）只能一起切到新组合：
     * 引擎回显已经更新了宿主 preedit 与横栏，这里一次性重建表头分段、左列备选和网格查询。
     */
    private suspend fun publishSegmentRewrite(
        snapshot: SegmentEditSnapshot,
        replacement: PreeditSegmentEditor.Replacement,
        focused: IntRange,
        startedAt: Long,
        connection: android.view.inputmethod.InputConnection,
    ) {
        if (!host.attached || host.service.inputSessionId != snapshot.session ||
            currentLayoutKey() != LAYOUT_26_KEY
        ) {
            abortSegmentRewrite("publish: stale session/layout")
            return
        }
        val newStart = replacement.caret - replacement.inserted.length
        segmentController.update(replacement.preedit, replacement.caret)
        val newFocus = segmentController.segments.indexOfFirst { it.first == newStart }
        if (newFocus < 0) {
            abortSegmentRewrite("publish: focus lost new=${replacement.preedit}")
            return
        }
        segmentController.select(newFocus)
        // 清掉查询缓存，让 renderSegmentHeader 按新焦点段重新拉一次网格与左列。
        segmentPreedit = ""
        segmentQuery = null
        bumpCompositionRevision(replacement.preedit)
        tappedSegment = newFocus
        val ready = withTimeoutOrNull(REWRITE_CONFIRM_TIMEOUT_MS) {
            val page = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                host.adapter.onPagesUpdatedFlow.first()
            }
            renderSegmentHeader(replacement.preedit)
            page.await()
        }
        if (!host.attached) return
        if (ready == null || connection !== host.service.currentInputConnection || host.service.inputSessionId != snapshot.session ||
            currentLayoutKey() != snapshot.layout || host.service.currentPreeditCode.lettersOnly() != replacement.preedit
        ) {
            abortSegmentRewrite("page timeout or stale composition")
            return
        }
        segmentRewriteInFlight = false
        host.updateEmptyState()
        Timber.d(
            "expanded-segment rewrite applied: %s -> %s focus=%s->%s host=%s strip=%s grid=%d left=%d elapsedMs=%d",
            replacement.replaced, replacement.inserted, focused, newStart,
            host.service.appliedHostComposition(), host.service.currentPreeditCode,
            host.candidateLayout.recyclerView.adapter?.itemCount ?: -1,
            segmentController.segments.size,
            SystemClock.uptimeMillis() - startedAt,
        )
        if (collapseAfterRewrite) collapseToKeyboard()
    }

    /**
     * 改段失败时不留半成品：清空快照并回到键盘。失败的中间 composing 由引擎回显自行恢复，
     * 展开窗里的旧表头/左列/网格一律不再展示（它们对应的是旧组合）。
     */
    private fun abortSegmentRewrite(reason: String) {
        Timber.d("expanded-segment rewrite aborted: %s", reason)
        segmentRewriteInFlight = false
        clearSegmentEdit()
        segmentController.update("")
        host.candidateLayout.hideHeader()
        if (host.attached) {
            runCatching { host.windowManager.attachWindow(KeyboardWindow) }
                .onFailure { Timber.w(it, "attach keyboard after segment rewrite abort failed") }
        }
    }

    private fun String.lettersOnly(): String =
        filter { it in 'a'..'z' || it in 'A'..'Z' }.lowercase()

    /** Refresh the live grid when the active syllable changes. */
    private fun reopenWithQuery(query: String?) {
        if (!host.attached) return
        val shownTexts = host.horizontalCandidate.visibleStripTexts()
        host.candidateLayout.hideSectionLabels()
        host.candidateLayout.recyclerView.adapter = host.adapter
        host.adapter.refreshWithOffset(0)
        host.restartPaging(0, query?.takeIf { it.isNotBlank() }, shownTexts)
        host.service.lifecycleScope.launch {
            delay(60)
            if (host.attached && segmentQuery == query) host.updateEmptyState()
        }
    }

    fun detach() {
        headerGeneration++
        focusedEdits = emptyList()
        segmentPreedit = ""
        segmentQuery = null
        segmentController.updateGrid("")
        tappedSegment = null
        compositionRevision++
        // M-34：窗口已离开，任何在途重写都不再拥有本视图；下一次附着不能被旧标志冻结。
        collapseAfterRewrite = false
        segmentRewriteJob?.cancel()
        segmentRewriteJob = null
        segmentRewriteInFlight = false
        // D-07: a detached window must not keep a live 改段 snapshot; a later tap on the old
        // left column would otherwise rewrite the wrong segment.
        clearSegmentEdit()
    }

    private companion object {
        /** M-34：改段只允许在 26 键引擎路径执行；九键本地组合不做左列改写。 */
        const val LAYOUT_26_KEY = "26"
        const val LAYOUT_NINE_KEY = "9"

        /** M-34：重放新串后等待宿主 + 引擎 + 横栏三方一致的上限。 */
        const val REWRITE_CONFIRM_TIMEOUT_MS = 900L
        const val REWRITE_TIMEOUT_MS = 4000L
    }
}
