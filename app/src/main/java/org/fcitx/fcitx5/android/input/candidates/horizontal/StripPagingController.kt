/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.Context
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.input.candidates.CandidateStripCapacity
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.candidates.EmailChipPaging
import org.fcitx.fcitx5.android.data.theme.*
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.candidates.CandidatePageState
import org.fcitx.fcitx5.android.input.candidates.CandidateChipText
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.mechdancer.dependency.manager.must

internal class StripPagingController(private val host: Host) {
    interface Host {
        val service: FcitxInputMethodService
        val engineBaseTexts: Array<String>
        val engineTotal: Int
        val panelPreedit: String
        val candidateRevision: Long
        val view: RecyclerView
        val fcitx: org.fcitx.fcitx5.android.daemon.FcitxConnection
        fun requestRender()
        fun dismissCandidateActions()
    }

    /**
     * G79: chips the strip fits on one page, captured by [renderCandidates].
     *
     * The "1/N" label used to take N from the expanded grid (about 137 deep-scan items ÷ 8),
     * which is unrelated to how many chips the strip itself holds. N is now
     * `ceil(stripPageItems / stripPageCapacity)`, so this field must always mirror the capacity
     * used by the frame that also updated [stripPageItems].
     */
    var stripPageCapacity = 1

    /**
     * G82: 折叠态候选条自己的页码（0 基）。展开窗有独立的 [CandidatePageState]；
     * preedit 变化或容量变化时归零，越界时夹回最后一页（见 [renderCandidates]）。
     */
    var stripPage = 0
    internal data class PendingEnginePage(val preedit: String, val texts: Array<String>, val requestedAt: Long)
    var pendingEnginePage: PendingEnginePage? = null
    var deepEvent: FcitxEvent.CandidateListEvent.Data? = null
    val deepWindow = DeepCandidateWindow()
    var deepStart = 0
    var deepActive = false
    var deepPage = 0
    var deepDisplayOffset = 0
    private var deepReverseProbe: Int? = null
    var deepForwardOffset = 0
    private var deepForwardEnded = false
    var deepClient = ""
    var deepPanel = ""
    var deepTexts = emptyArray<String>()
    var deepIndices = IntArray(0)
    private var deepJob: Job? = null
    private var deepRequestSerial = 0L
    private val deepPrefetch = DeepCandidatePrefetch<org.fcitx.fcitx5.android.core.GuardedCandidateWindow>(1500L)
    private var deepPrefetchJob: Job? = null
    private var deepPrefetchExpiry: Job? = null

    private fun clearDeepPrefetch() {
        deepPrefetchJob?.cancel()
        deepPrefetchJob = null
        deepPrefetchExpiry?.cancel()
        deepPrefetchExpiry = null
        deepPrefetch.clear()
    }

    fun resetDeepCandidates() {
        clearDeepPrefetch()
        deepJob?.cancel()
        deepJob = null
        deepRequestSerial++
        deepEvent = null
        deepActive = false
        deepPage = 0
        deepReverseProbe = null
        deepForwardOffset = 0
        deepForwardEnded = false
        deepTexts = emptyArray()
        deepIndices = IntArray(0)
        deepWindow.reset()
    }

    /**
     * G82: 折叠分页的「完整候选条」长度，与 [stripPageCapacity] 同一帧写入。邮箱后缀行由
     * `EmailChipPaging` 自己分页，这里记完整后缀数，免得页码借用引擎的深扫 total。
     */
    var stripPageItems = 0

    /** A resized strip starts at the front. A shrinking result stays on its last usable page. */
    fun preparePage(capacity: Int): IntRange {
        if (capacity != stripPageCapacity) stripPage = 0
        stripPageCapacity = capacity
        stripPage = stripPage.coerceIn(0, CandidateStripPaging.pageCount(stripPageItems, capacity) - 1)
        if (!deepActive || emailPageChips.isNotEmpty())
            return StripPageSlice.slice(stripPageItems, capacity, stripPage)
        deepPage = deepPage.coerceIn(0, CandidateStripPaging.pageCount(deepTexts.size, capacity) - 1)
        return StripPageSlice.slice(deepTexts.size, capacity, deepPage)
    }

    // v0.5.8：`@` 后缀行不是引擎候选，没有 offsetCandidatePage 可翻；这一行由候选条自己
    // 按可见容量切片并在本行内翻页。emailPageChips 保留完整 8 个，供展开窗与翻页共用。
    var emailPage = 0
        private set
    private var emailPageCount = 1
    var emailPageChips: List<String> = emptyList()
        private set

    /** The suffix row pages locally even when the engine has no candidates. Keep
     * the complete list for expansion, but size the visible slice against the view. */
    fun prepareEmailPage(context: Context, chips: List<String>): Int {
        if (chips.isEmpty()) {
            emailPage = 0
            emailPageCount = 1
            emailPageChips = emptyList()
            return 0
        }
        val capacity = CandidateStripCapacity.capacity(
            host.view.width,
            context.dp(CandidateStripCapacity.EMAIL_CHIP_WIDTH_DP),
            chips.size,
            context.dp(CandidateStripCapacity.TRAILING_RESERVE_DP)
        ).coerceAtMost(MAX_EMAIL_CHIPS_PER_PAGE)
        emailPageCount = EmailChipPaging.pageCount(chips.size, capacity)
        emailPage = EmailChipPaging.clampPage(emailPage, emailPageCount)
        emailPageChips = chips
        return capacity
    }

    private fun prefetchDeepWindow(event: FcitxEvent.CandidateListEvent.Data, revision: Long) {
        if (event !== deepEvent || revision != host.candidateRevision || deepActive || deepForwardEnded || deepJob?.isActive == true ||
            NineKeyLocalCandidates.preedit() != null || !host.service.isInputViewShown || !host.view.isAttachedToWindow) return
        val connection = host.service.currentInputConnection ?: return
        val owner = host.service.inputSessionId
        val movement = host.service.directEditGeneration
        val offset = deepForwardOffset
        clearDeepPrefetch()
        val token = deepPrefetch.begin(event, connection, owner, movement, revision, offset)
        deepPrefetchJob = host.service.lifecycleScope.launch {
            val result = runCatching { host.fcitx.runOnReady { getCandidatesForEvent(event, offset, 16) } }.getOrNull() ?: return@launch
            if (event !== deepEvent || revision != host.candidateRevision || owner != host.service.inputSessionId ||
                movement != host.service.directEditGeneration || connection !== host.service.currentInputConnection ||
                deepActive || !host.service.isInputViewShown || !host.view.isAttachedToWindow ||
                !runCatching { host.fcitx.runImmediately { isCandidateEventCurrent(event, result.client, result.panel) } }.getOrDefault(false)) return@launch
            if (deepPrefetch.publish(token, result, android.os.SystemClock.uptimeMillis())) {
                deepPrefetchExpiry = host.service.lifecycleScope.launch {
                    delay(1500L)
                    deepPrefetch.expire(token)
                }
            }
        }
    }

    private fun loadDeepWindow(request: DeepCandidateWindow.Request, backwards: Boolean, fallback: Boolean) {
        val event = deepEvent ?: return
        val revision = host.candidateRevision
        val owner = host.service.inputSessionId
        val movement = host.service.directEditGeneration
        val connection = host.service.currentInputConnection ?: run {
            if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "no_connection")
            return
        }
        val cached = if (!backwards) deepPrefetch.take(event, connection, owner, movement, revision,
            request.offset, android.os.SystemClock.uptimeMillis()) else null
        clearDeepPrefetch()
        val serial = ++deepRequestSerial
        if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "request offset=" + request.offset)
        deepJob?.cancel()
        deepJob = host.service.lifecycleScope.launch {
            var current = request
            var prefetched = cached
            // Bound each gesture, even when all candidates in a native window are hidden.
            repeat(4) {
                val ready = prefetched
                prefetched = null
                val result = if (ready != null && runCatching {
                        host.fcitx.runImmediately { isCandidateEventCurrent(event, ready.client, ready.panel) }
                    }.getOrDefault(false)) ready
                else host.fcitx.runOnReady { getCandidatesForEvent(event, current.offset, current.limit) }
                var stale = 0
                if (serial != deepRequestSerial) stale = stale or 1
                if (event !== deepEvent || revision != host.candidateRevision) stale = stale or 2
                if (owner != host.service.inputSessionId || movement != host.service.directEditGeneration) stale = stale or 4
                if (connection !== host.service.currentInputConnection) stale = stale or 8
                if (!host.service.isInputViewShown || !host.view.isAttachedToWindow) stale = stale or 16
                if (stale != 0) {
                    if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "ui_stale mask=" + stale)
                    return@launch
                }
                if (result == null || !deepWindow.accept(current, result.candidates.size)) return@launch
                if (!backwards) {
                    deepForwardOffset = current.offset + result.candidates.size
                    deepForwardEnded = result.candidates.size < current.limit
                }
                if (result.candidates.isEmpty()) {
                    if (fallback && current.offset == deepStart) {
                        pendingEnginePage = PendingEnginePage(host.panelPreedit, host.engineBaseTexts.copyOf(), android.os.SystemClock.uptimeMillis())
                        host.service.postFcitxJob {
                            if (serial == deepRequestSerial && event === deepEvent && revision == host.candidateRevision &&
                                owner == host.service.inputSessionId && movement == host.service.directEditGeneration &&
                                connection === host.service.currentInputConnection && host.service.isInputViewShown && host.view.isAttachedToWindow) {
                                offsetCandidatePageForEvent(event)
                            }
                        }
                    }
                    return@launch
                }
                val visible = HiddenCandidates.visible(result.candidates, IntArray(result.candidates.size) { current.indexAt(it) })
                val (texts, indices) = CandidateChipText.dropInvisible(visible.texts, visible.nativeIndices)
                if (texts.isNotEmpty()) {
                    deepTexts = texts
                    deepIndices = indices
                    deepClient = result.client
                    deepPanel = result.panel
                    deepActive = true
                    deepDisplayOffset = current.offset
                    deepReverseProbe = null
                    if (backwards) {
                        deepForwardOffset = current.offset + result.candidates.size
                        deepForwardEnded = result.candidates.size < current.limit
                    }
                    if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "window offset=" + current.offset + " count=" + result.candidates.size)
                    deepPage = if (backwards) CandidateStripPaging.pageCount(texts.size, stripPageCapacity) - 1 else 0
                    host.view.scrollToPosition(0)
                    host.requestRender()
                    return@launch
                }
                if (backwards) {
                    if (current.offset <= deepStart) {
                        deepActive = false
                        deepReverseProbe = null
                        deepWindow.reset()
                        deepForwardOffset = deepStart
                        deepForwardEnded = false
                        host.view.scrollToPosition(0)
                        host.requestRender()
                        return@launch
                    }
                    val previous = (current.offset - 16).coerceAtLeast(deepStart)
                    deepReverseProbe = previous
                    current = deepWindow.requestAt(previous)
                } else {
                    if (deepForwardEnded) return@launch
                    current = deepWindow.requestAt(deepForwardOffset)
                }
            }
        }
    }

    fun pageCandidates(delta: Int) {
        host.dismissCandidateActions()
        deepJob?.cancel()
        deepRequestSerial++
        if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "page delta=" + delta + " page=" + stripPage +
            " pages=" + CandidateStripPaging.pageCount(stripPageItems, stripPageCapacity) +
            " start=" + deepStart + " event=" + (if (deepEvent != null) 1 else 0) +
            " nine=" + (if (NineKeyLocalCandidates.preedit() != null) 1 else 0) +
            " active=" + (if (deepActive) 1 else 0) + " end=" + (if (deepForwardEnded) 1 else 0))
        // v0.5.8：邮箱后缀行没有引擎分页，交给本条自己的页码；否则 8 个后缀里第 3 个起
        // 永远不可见。
        if (emailPageChips.isNotEmpty()) {
            val next = EmailChipPaging.clampPage(emailPage + delta, emailPageCount)
            if (next != emailPage) {
                emailPage = next
                host.requestRender()
            }
            return
        }
        if (deepActive) {
            if (delta > 0) deepReverseProbe = null
            val pages = CandidateStripPaging.pageCount(deepTexts.size, stripPageCapacity)
            if (delta > 0 && deepPage + 1 < pages) {
                deepPage++
                host.view.scrollToPosition(0)
                host.requestRender()
            } else if (delta < 0 && deepPage > 0) {
                deepPage--
                host.view.scrollToPosition(0)
                host.requestRender()
            } else if (delta < 0 && deepDisplayOffset <= deepStart) {
                deepActive = false
                deepWindow.reset()
                deepForwardOffset = deepStart
                deepForwardEnded = false
                host.view.scrollToPosition(0)
                host.requestRender()
            } else if (delta < 0) {
                loadDeepWindow(deepWindow.requestAt(deepReverseProbe ?: (deepDisplayOffset - 16).coerceAtLeast(deepStart)), backwards = true, fallback = false)
            } else {
                if (!deepForwardEnded) loadDeepWindow(deepWindow.requestAt(deepForwardOffset), backwards = false, fallback = false)
            }
            return
        }
        // First traverse the slices already received, including keyboard-local candidates.
        // Keep the existing engine-page fallback at the edges for pageable engine lists.
        val pages = CandidateStripPaging.pageCount(stripPageItems, stripPageCapacity)
        val next = if (delta > 0) StripPageSlice.nextPage(stripPage, pages)
            else (stripPage - 1).coerceAtLeast(0)
        if (next != stripPage) {
            stripPage = next
            host.requestRender()
            if (delta > 0 && next == pages - 1 && deepEvent != null && deepStart > 0 &&
                NineKeyLocalCandidates.preedit() == null) {
                val event = deepEvent!!
                val revision = host.candidateRevision
                host.view.postOnAnimation {
                    if (stripPage == next && event === deepEvent && revision == host.candidateRevision)
                        prefetchDeepWindow(event, revision)
                }
            } else clearDeepPrefetch()
            return
        }
        if (NineKeyLocalCandidates.preedit() != null || (host.engineTotal <= 0 && deepStart == 0)) return
        if (delta > 0 && deepEvent != null && deepStart > 0) {
            if (!deepForwardEnded) loadDeepWindow(deepWindow.requestAt(deepForwardOffset), backwards = false, fallback = true)
            return
        }
        // CandidateListEvent has no page identity. Keep the old slice only until a changed
        // engine frame arrives; an unchanged/no-op page request must not jump to the start.
        pendingEnginePage = PendingEnginePage(host.panelPreedit, host.engineBaseTexts.copyOf(), android.os.SystemClock.uptimeMillis())
        host.fcitx.launchOnReady { it.offsetCandidatePage(delta) }
    }
}
