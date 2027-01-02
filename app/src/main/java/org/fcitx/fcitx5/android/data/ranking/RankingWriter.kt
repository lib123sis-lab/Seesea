/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Companion.WRITE_BATCH_DELAY_MS
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Companion.WRITE_BATCH_SIZE
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Storage
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Single serialized writer for edits and flush barriers. Disk IO never holds the ranking lock. */
internal class RankingWriter(
    private val lock: Any,
    private val rows: Map<Key, Row>,
    private val skips: Map<Key, SkipRow>,
    private val storage: Storage,
    private val skipStorage: Storage?,
    private val selectionStorage: Storage?,
    private val journal: RankingJournal?,
    private val ensureLoaded: () -> Boolean,
) {
    fun markDirty() = dirty.set(true)
    fun markSkipsDirty() = skipsDirty.set(true)
    /** E3: true when [skips] changed and `skips.tsv` needs to be rewritten. */
    private val skipsDirty = AtomicBoolean(false)

    val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "user-candidate-ranking").apply { isDaemon = true }
    }
    private var pendingRecords = 0
    private var writeToken: Any? = null
    private val dirty = AtomicBoolean(false)

    // Capture both counters atomically. Sort and encode outside the keystroke lock.
    fun copyUsageLocked() = rows.mapValues { (_, row) ->
        Row(row.count, row.lastUsedMs, row.taps).also { it.lastTapMs = row.lastTapMs }
    }

    fun flushTask() = executor.submit<Boolean> {
        synchronized(lock) {
            writeToken = null
            pendingRecords = 0
        }
        ensureLoaded() && flushPendingNow()
    }

    /**
     * 257: 500ms 空闲窗口或攒够 [WRITE_BATCH_SIZE] 条记录时落盘。同一窗口内的多次 record
     * （点选 + 自动上屏 + 撤销）写入同一批。显式落盘后旧定时任务不得再触发重试。
     */
    fun enqueueSave() {
        dirty.set(true)
        synchronized(lock) {
            val delay = when (++pendingRecords) {
                1 -> WRITE_BATCH_DELAY_MS
                WRITE_BATCH_SIZE -> 0L
                else -> return
            }
            val token = Any()
            writeToken = token
            executor.schedule({
                synchronized(lock) {
                    if (writeToken !== token) return@schedule
                    writeToken = null
                    pendingRecords = 0
                }
                flushPendingNow()
            }, delay, TimeUnit.MILLISECONDS)
        }
    }

    private fun flushPendingNow(): Boolean {
        if (!dirty.get()) return true
        if (!ensureLoaded()) return false
        if (!dirty.compareAndSet(true, false)) return true
        if (journal != null) {
            val batch = synchronized(lock) { journal.capture(rows, skips) }
            try {
                journal.save(batch)
            } catch (_: Exception) {
                if (batch.all) synchronized(lock) { journal.rewriteAll() }
                dirty.set(true)
                return false
            }
        } else {
            writeSnapshot()
            if (dirty.get()) return false
        }
        return true
    }

    private fun writeSnapshot() {
        val snapshot = synchronized(lock) { copyUsageLocked() }
        val text = LearningTableCodec.serialize(snapshot)
        val selections = selectionStorage?.let { RankingStorage.serializeSelections(snapshot) }
        runCatching {
            storage.write(text)
            if (selections != null) selectionStorage?.write(selections)
        }.onFailure { dirty.set(true) }
        // E3: 跳过表只在有改动时重写，避免每次点选都多一次 IO。
        val skipFile = skipStorage ?: return
        if (!skipsDirty.compareAndSet(true, false)) return
        val skipText = synchronized(lock) { LearningTableCodec.serializeSkips(skips) }
        runCatching { skipFile.write(skipText) }.onFailure { skipsDirty.set(true); dirty.set(true) }
    }

}
