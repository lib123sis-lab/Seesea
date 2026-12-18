// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.view.View
import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyExpandedExtras
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import timber.log.Timber

/** Prefetches only dropdown candidates. A superseded scan cannot replace the latest list. */
internal class NineKeyExpandedRecall(
    private val host: android.view.View,
    private val currentDigits: () -> String,
    private val prefixReady: () -> Unit,
) {
    private companion object {
        /**
         * 卡顿整改：展开窗深前缀预取的静默窗口。比一次快速连打的间隔（约 60–100 ms）长，
         * 又短到用户停手后点开下拉前就绪。
         */
        private const val DEEP_SCAN_DELAY_MS = 120L
    }

    fun cancel() {
        pendingDeepScan = null
        host.removeCallbacks(deepScanTask)
    }

    fun flush() {
        host.removeCallbacks(deepScanTask)
        runDeepScan(requireAttached = false)
    }

    private var pendingDeepScan: DeepScan? = null
    private val deepScanTask = Runnable { runDeepScan(requireAttached = true) }

    /** 深前缀预取的专用后台线程：只做两次只读扫描，算完回主线程发布。 */
    private val deepScanExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "ninekey-deepscan").apply { isDaemon = true }
    }
    private var pendingPrefix: Pair<NineKeyAll, String>? = null

    fun lookupExact(task: Runnable) = deepScanExecutor.execute(task)

    fun warmPrefix(table: NineKeyAll, bucket: String) {
        val request = table to bucket
        if (pendingPrefix == request) return
        pendingPrefix = request
        deepScanExecutor.execute {
            val ready = runCatching {
                table.warmPrefix(bucket)
                table.residentPrefix(bucket) != null
            }.onFailure { Timber.w(it, "Nine-key prefix warmup failed") }.getOrDefault(false)
            host.post {
                if (pendingPrefix !== request) return@post
                pendingPrefix = null
                if (!ready || !host.isAttachedToWindow || NineKeyLexicon.current()?.all !== table ||
                    !NineKeyCandidateRules.digitsOnly(currentDigits()).startsWith(bucket)) return@post
                prefixReady()
            }
        }
    }

    /**
     * 卡顿整改：把展开窗的深前缀预取从「每键立刻扫两遍表」改成「手停下来再扫」。
     *
     * 这两次扫描只服务于展开窗；连打时用户看不到结果，却要为每一次按键付出两次表查询。
     * 现在按 [DEEP_SCAN_DELAY_MS] 去抖：一串输入只会真的扫一次。用户点开下拉时 [onDetach]
     * 会同步 flush 一次，所以深度候选不会因为去抖而缺失。
     */
    fun scheduleDeepScan(
        pickedInitials: String?,
        digits: String,
        table: NineKeyLexicon.Snapshot?,
        otherWords: List<String>,
        published: List<String>,
        selectedSyllables: List<String>?,
    ) {
        if (table == null || digits.length < NineKeyCandidateRules.MIN_DIGITS) return
        pendingDeepScan = DeepScan(digits, table, otherWords, published, pickedInitials, selectedSyllables)
        host.removeCallbacks(deepScanTask)
        host.postDelayed(deepScanTask, DEEP_SCAN_DELAY_MS)
    }

    /**
     * @param requireAttached true = 定时器触发的常规路径（视图已经 detach 就丢弃）；false =
     *   [onDetach] 里的同步 flush（此刻视图正在 detach，恰恰是要为展开窗准备数据的时候）。
     */
    private fun runDeepScan(requireAttached: Boolean) {
        val scan = pendingDeepScan ?: return
        if (requireAttached && !host.isAttachedToWindow) return
        // 按键已经继续走远：这次的预取属于上一个前缀，直接作废，下一次按键会重新排。
        if (NineKeyCandidateRules.digitsOnly(currentDigits()) != scan.digits) return
        // 卡顿整改：两次表扫描（全表 + 索引）原来是主线程任务，用户停顿后 120ms 正好落在他
        // 下一次按键之前，表现出来就是「打字时偶发一卡」。常规路径搬到后台线程算，算完再回
        // 主线程发布；只有 onDetach 的同步 flush 留在当前线程（那一刻本来要立刻给展开窗备料）。
        if (!requireAttached) {
            pendingDeepScan = null
            publishDeepScan(scan, computeDeepScan(scan))
            return
        }
        deepScanExecutor.execute {
            val deep = computeDeepScan(scan)
            host.post {
                if (!host.isAttachedToWindow) return@post
                if (pendingDeepScan !== scan) return@post
                if (NineKeyCandidateRules.digitsOnly(currentDigits()) != scan.digits) return@post
                pendingDeepScan = null
                publishDeepScan(scan, deep)
            }
        }
    }

    private fun computeDeepScan(scan: DeepScan): List<String> =
        NineKeyPerf.timedMicros("publish.deepScan") {
            val deep = LinkedHashSet<String>()
            // Only an explicit complete initials selection enables this separate exact group.
            val exactInitials = NineKeyExpandedExtras.selectedInitials(
                scan.table.rankedInitials, scan.digits, scan.selectedInitials
            )
            deep += exactInitials
            // Exact hotword initials are a bounded, pre-indexed expanded-only source.
            // Keep them before deep prefix completions so the expanded cap cannot hide them.
            deep += NineKeyExpandedExtras.shortInitials(scan.table.shortHotwords, scan.digits)
            val moreFull = ArrayList<String>(48)
            scan.table.full.appendPrefix(scan.digits, moreFull, null, 48)
            deep += moreFull
            val moreIndex = ArrayList<String>(24)
            scan.table.index.appendPrefixWords(scan.digits, moreIndex, 24)
            deep += moreIndex
            val selected = scan.selectedSyllables
            val filter = scan.selectedInitials.orEmpty()
            when {
                selected != null -> deep.filter {
                    NineKeyInitialsFilter.matchesSegmentation(scan.table.full.pinyinOf(it), selected)
                }
                // A delayed prefix scan must not undo the explicit left-column filter.
                // Exact initials can have a different primary reading (polyphones).
                filter.isNotEmpty() -> deep.filter {
                    it in exactInitials || NineKeyInitialsFilter.matches(scan.table.full.pinyinOf(it), filter)
                }
                else -> deep.toList()
            }
        }

    private fun publishDeepScan(scan: DeepScan, deep: List<String>) {
        NineKeyLocalCandidates.setExpandedExtra(
            (scan.otherWords + deep).filterNot { it in scan.published }
        )
    }

    /** 一次待执行的深前缀预取（去抖 + 前缀校验都需要这些快照）。 */
    private class DeepScan(
        val digits: String,
        val table: NineKeyLexicon.Snapshot,
        val otherWords: List<String>,
        val published: List<String>,
        val selectedInitials: String?,
        val selectedSyllables: List<String>?,
    )
}
