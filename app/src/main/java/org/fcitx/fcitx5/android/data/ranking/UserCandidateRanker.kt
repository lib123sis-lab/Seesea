/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.ranking

import java.util.concurrent.atomic.AtomicBoolean
import org.fcitx.fcitx5.android.data.style.StyleProfileStore
import android.content.Context
import java.io.File
import java.io.IOException
import java.util.Locale
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.cleanWord
import org.fcitx.fcitx5.android.data.pinyin.MathSymbolSuggestions
import java.util.concurrent.TimeUnit
import org.fcitx.fcitx5.android.data.ranking.LearnedCandidateScoring.SelectionSlots

/**
 * The in-memory index owns ranking and selection history. [RankingStorage] hydrates it
 * before pending mutations run. A single writer persists atomic snapshots and [RankingJournal] deltas.
 */
class UserCandidateRanker(
    private val storage: Storage,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxRows: Int = Int.MAX_VALUE,
    /** 二.3：一个候选连续被划过多少次触发一次降权（默认 3）。 */
    private val passesBeforeCooldown: Int = IGNORE_PASSES_BEFORE_COOLDOWN,
    /** 二.3：上屏后又删除一次扣多少权重（默认 1.5，大于一次选中的 +1.0）。 */
    private val deletedAfterCommitWeight: Double = DELETE_AFTER_COMMIT_WEIGHT,
    /** 二.3：切走输入法/键盘一次扣多少权重（默认 1.0）。 */
    private val switchedWeight: Double = SWITCHED_WEIGHT,
    /** E3：跳过计数落盘用的第二份存储（`filesDir/user-ranking/skips.tsv`）。 */
    private val skipStorage: Storage? = null,
    private val selectionStorage: Storage? = null,
) {

    /** Minimal storage abstraction so the core can be unit tested without Android. */
    interface Storage {
        fun read(): String?
        fun write(content: String)
    }

    /** Default [Storage] backed by a file with atomic replace semantics. */
    class FileStorage(
        internal val file: File,
        internal val replace: (File, File) -> Unit = { source, target ->
            if (!source.renameTo(target)) throw IOException("Cannot replace ranker file")
        }
    ) : Storage {
        internal val disk = LearningMemory.FileStorage(file, replace)
        internal fun deltaStorage() = FileStorage(File(file.parentFile, file.name + ".delta"), replace)
        override fun read() = disk.read()
        override fun write(content: String) = disk.write(content)
    }

    /** How a candidate was used. */
    enum class Kind {
        /** The user explicitly picked this candidate. */
        SELECT,

        /** The candidate was committed by the keyboard without an explicit tap. */
        AUTO_COMMIT,

        /** The user undid a previous commit; best-effort inverse of one [SELECT]. */
        UNDO,

        /** The user asked the keyboard to forget this choice. */
        FORGET,
    }

    /** Read-only view of one stored row, for debugging and tests. */
    data class Entry(val code: String, val word: String, val count: Double, val lastUsedMs: Long)

    private val index = LearnedWordIndex()
    private val rows get() = index.rows
    private val partial = PartialCommitJoiner()

    internal fun sharedMove(words: List<String>, code: String = ""): Pair<Int, Int>? {
        if (!ready || words.size < 2) return null
        val now = clock()
        return synchronized(lock) { index.sharedMove(words, codeOf(code), now) }
    }

    private val lock = Any()
    private val journal = if (storage is FileStorage && selectionStorage is FileStorage && skipStorage is FileStorage)
        RankingJournal(storage, selectionStorage, skipStorage) else null
    private val beforeLoad = ArrayList<() -> Unit>()

    /** B4 cooldown: consecutive times a visible candidate was passed over. */
    private val ignoredPasses = LinkedHashMap<Key, Int>()

    /** E3：连续被跳过（同码下出现过、但用户选了别的词）的次数。 */

    private fun activeSkips(row: SkipRow?, now: Long): Int =
        if (row == null || now - row.lastAtMs >= SKIP_EXPIRY_MS) 0 else row.skips

    private val skips = LinkedHashMap<Key, SkipRow>()

    private val readingsIndex = LearnedReadingQueries(lock, index, skips, clock, ::activeSkips)
    private val writer = RankingWriter(lock, index.rows, skips, storage, skipStorage, selectionStorage,
        journal, ::ensureLoaded)
    private val executor get() = writer.executor
    private fun enqueueSave() = writer.enqueueSave()

    /** True only after the lazy load finished and [rows] is safe to read without waiting. */
    @Volatile
    private var ready = false

    @Volatile
    private var nineKeyReady = false

    /** 二.2/三.4: optional three-layer memory (session / per-app bucket / long term). */
    @Volatile
    private var memory: LearningMemory? = null

    /** Package name of the app that owns the current input session, used as the memory bucket key. */
    @Volatile
    private var currentPackage: String = LearningMemory.DEFAULT_PACKAGE

    /** Records a usage event for [word] under the normalized input [code]. */

    fun record(
        word: String,
        code: String,
        kind: Kind,
        alias: String? = null,
        /** 二.2: memory bucket override; null means [currentPackage]. */
        pkg: String? = null,
    ) {
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return
        val now = clock()
        val normalizedWord = cleanWord(word) ?: return
        val primary = Key(normalizedCode, normalizedWord)
        // A named operator consumes the full spelling. Never join it with the next selection.
        val operator = kind == Kind.SELECT && primary.isNamedOperator()
        val joined = if (kind == Kind.SELECT && !operator) partial.resolve(word, normalizedCode, now) else null
        applyOrDefer {
            // Record the literal choice even if a later segment completes the phrase.
            applyRecordLocked(primary, kind, now)
            if (kind == Kind.SELECT) {
                rows[primary]?.let { row ->
                    setTapsLocked(primary, row, minOf(255, row.taps + 1), now, operator)
                }
            }
            if (joined != null) {
                cleanWord(joined.word)?.let { applyRecordLocked(Key(joined.code, it), kind, now) }
            }
            // Share across layouts. Queries take the larger weight, never the sum.
            val aliasCode = alias?.let(::codeOf)?.takeIf { it.isNotEmpty() && it != normalizedCode }
            if (aliasCode != null) applyRecordLocked(Key(aliasCode, normalizedWord), kind, now, alias = true)
            // E3: 选中即清空该词的连续跳过计数。惩罚描述的是「一直不选它」，一旦选了就不再成立，
            // 否则三次跳过会变成永久 -0.1，用户再也拾不回来。
            if (kind == Kind.SELECT || kind == Kind.AUTO_COMMIT) {
                ignoredPasses.remove(Key(normalizedCode, normalizedWord))
                if (aliasCode != null) ignoredPasses.remove(Key(aliasCode, normalizedWord))
                var cleared = clearSkipLocked(Key(normalizedCode, normalizedWord))
                if (aliasCode != null) {
                    cleared = clearSkipLocked(Key(aliasCode, normalizedWord)) || cleared
                }
                // 半截提交补齐得到的整词也一并洗白，避免词组行带着旧的跳过记录。
                if (joined != null) {
                    cleanWord(joined.word)?.let { cleared = clearSkipLocked(Key(joined.code, it)) || cleared }
                }
                if (cleared) writer.markSkipsDirty()
            }
            trimToLimitLocked()
        }
        mirrorRecordToMemory(normalizedWord, kind, now, bucket(pkg))
        enqueueSave()
    }

    private fun Key.isNamedOperator() = word.length == 1 && !word[0].isLetterOrDigit() &&
        MathSymbolSuggestions.match(code) == word

    /** Symbols reserve slots for their exact code only, including after reload or backup restore. */
    private fun setTapsLocked(
        key: Key, row: Row, count: Int, at: Long, operator: Boolean = key.isNamedOperator()
    ): Boolean {
        if (!operator && !key.word.all { it in '一'..'鿿' }) return false
        row.taps = count
        row.lastTapMs = at
        if (!operator) index.rememberTap(key.word, row)
        return true
    }

    /** 二.2: resolves the memory bucket, falling back to the session package. */
    private fun bucket(pkg: String?): String =
        pkg?.trim()?.takeIf { it.isNotEmpty() } ?: currentPackage

    /** 二.2: the memory this ranker mirrors into, or null when the feature is off. */
    fun attachedMemory(): LearningMemory? = memory

    /** 二.2: enables the three-layer memory bridge. */
    fun attachMemory(memory: LearningMemory?) {
        this.memory = memory
    }

    /** 二.2: app that owns the current input session; drives the per-app memory bucket. */
    fun setCurrentPackage(pkg: String?) {
        currentPackage = pkg?.trim()?.takeIf { it.isNotEmpty() } ?: LearningMemory.DEFAULT_PACKAGE
    }

    /** 二.2: current memory bucket key (never blank). */
    fun memoryPackage(): String = currentPackage

    /**
     * 二.2/三.4: feeds the same positive/negative usage event into [LearningMemory] so the
     * three-layer store (session + app bucket + long term) stays in sync with `usage.tsv`.
     *
     * Only called after the ranker row has been updated, and only when a memory is attached, so
     * tests and call sites that never call [attachMemory] see exactly the old behaviour.
     */
    private fun mirrorRecordToMemory(word: String, kind: Kind, now: Long, pkg: String) {
        val mem = memory ?: return
        runCatching {
            when (kind) {
                Kind.SELECT -> {
                    mem.record(pkg, word, now, LearningSignal.SELECTED.memoryWeight)
                    mem.noteSelected(pkg, word)
                }

                Kind.AUTO_COMMIT -> mem.record(pkg, word, now, LearningSignal.COMMITTED.memoryWeight)

                Kind.UNDO -> mem.penalize(pkg, word, 1.0, now)

                // FORGET halved the ranker row; mirror as a half-strength penalty so the memory
                // layer retains its count until the user changes it.
                Kind.FORGET -> mem.penalize(pkg, word, 0.5, now)
            }
        }
    }

    private fun applyRecordLocked(key: Key, kind: Kind, now: Long, alias: Boolean = false) {
        journal?.touch(key)
        val row = rows[key]
        when (kind) {
            Kind.SELECT -> {
                if (row == null) index.addRowLocked(key, Row(1.0, now))
                else {
                    row.count = row.count + 1.0
                    row.lastUsedMs = now
                }
            }

            Kind.AUTO_COMMIT -> {
                if (row == null) index.addRowLocked(key, Row(0.5, now))
                else {
                    row.count = row.count + 0.5
                    row.lastUsedMs = now
                }
            }

            Kind.UNDO -> {
                if (row != null) {
                    if (!alias) row.taps = maxOf(0, row.taps - 1)
                    row.count -= 1.0
                    if (row.count <= 0.0) index.removeRowLocked(key)
                }
            }

            Kind.FORGET -> {
                if (row != null) {
                    row.taps = 0
                    row.count = maxOf(0.05, row.count / 2.0)
                }
            }
        }
    }

    /** Queues [record] on the ranking writer thread. */
    fun recordAsync(word: String, code: String, kind: Kind, alias: String? = null) {
        executor.execute {
            runCatching { record(word, code, kind, alias) }
            // G53：上屏内容同时喂给风格画像（失败不影响学习链路）。
            runCatching { StyleProfileStore.observe(word) }
        }
    }

    /**
     * B4 cooldown: a candidate the user passed over (it stayed visible while another word was
     * chosen) is counted; three consecutive passes halve its weight through [Kind.FORGET].
     * The counter resets as soon as the word is selected. No preference is involved.
     */
    fun noteIgnored(word: String, code: String, pkg: String? = null) {
        val key = Key(codeOf(code), cleanWord(word) ?: return)
        if (key.code.isEmpty()) return
        // Cold-start passes must never queue an empty usage snapshot before disk
        // has been read. Loading from a candidate tap must also stay off the UI.
        if (!ready) {
            val app = bucket(pkg)
            executor.execute { applyIgnored(key, app) }
            return
        }
        applyIgnored(key, bucket(pkg))
    }

    private fun applyIgnored(key: Key, pkg: String) {
        var changed = false
        applyOrDefer {
            val count = (ignoredPasses[key] ?: 0) + 1
            if (count >= passesBeforeCooldown.coerceAtLeast(1)) {
                ignoredPasses.remove(key)
                // Passive skips cool frequency only. They are not a user request
                // to forget the direct taps that own the first two positions.
                val row = rows[key]
                if (row != null) {
                    journal?.touch(key)
                    row.count = maxOf(0.05, row.count / 2.0)
                    changed = true
                }
            } else {
                ignoredPasses[key] = count
                if (ignoredPasses.size > PASS_CACHE_LIMIT) ignoredPasses.remove(ignoredPasses.keys.first())
            }
        }
        // 三.4: PASSED_OVER is a raw signal; the memory layer runs its own three-pass cooldown,
        // so a single pass is forwarded instead of the already-halved FORGET event.
        memory?.let { mem -> runCatching { mem.notePassedOver(bucket(pkg), key.word) } }
        if (changed || !ready) enqueueSave()
    }

    /** 二.3：候选停留在首屏却被用户划过。 */
    fun notePassedOver(word: String, code: String, pkg: String? = null) = noteIgnored(word, code, pkg)

    /** 二.3：上屏之后又把这个词删掉。 */
    fun noteDeletedAfterCommit(word: String, code: String, pkg: String? = null) {
        applyPenalty(word, code, deletedAfterCommitWeight, deleted = true)
        val cleaned = cleanWord(word) ?: return
        memory?.let { mem -> runCatching { mem.noteDeleted(bucket(pkg), cleaned) } }
    }

    /** 二.3：用户切走输入法或收起键盘，拼音串还没上屏。 */
    fun noteSwitched(word: String, code: String, pkg: String? = null) {
        applyPenalty(word, code, switchedWeight)
        val cleaned = cleanWord(word) ?: return
        val bucketKey = bucket(pkg)
        memory?.let { mem ->
            // A switch-away also ends the typing session, so the session layer is dropped too.
            runCatching {
                mem.noteSwitched(bucketKey, cleaned)
                mem.clearSession()
            }
        }
    }

    private fun applyPenalty(word: String, code: String, amount: Double, deleted: Boolean = false) {
        if (amount <= 0.0) return
        val key = Key(codeOf(code), cleanWord(word) ?: return)
        if (key.code.isEmpty()) return
        var changed = false
        applyOrDefer {
            ignoredPasses.remove(key)
            val row = rows[key]
            if (row != null) {
                journal?.touch(key)
                if (deleted) row.taps = maxOf(0, row.taps - 1)
                row.count -= amount
                if (row.count <= 0.0) index.removeRowLocked(key)
                changed = true
            }
        }
        if (changed || !ready) enqueueSave()
    }

    /** B4: choosing the word cancels its pending ignore cooldown. */
    fun noteSelected(word: String, code: String, pkg: String? = null) {
        val key = Key(codeOf(code), cleanWord(word) ?: return)
        synchronized(lock) { ignoredPasses.remove(key) }
        memory?.let { mem -> runCatching { mem.noteSelected(bucket(pkg), key.word) } }
    }

    /** E3：记一次「跳过」——同一个码下这个词出现过，用户却选了别的。 */
    fun recordSkip(code: String, word: String, now: Long = clock()) {
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return
        val normalizedWord = cleanWord(word) ?: return
        applyOrDefer {
            val key = Key(normalizedCode, normalizedWord)
            val row = skips[key]
            if (row == null) {
                skips[key] = SkipRow(1, now)
            } else {
                row.skips = activeSkips(row, now).coerceAtMost(Int.MAX_VALUE - 1) + 1
                row.lastAtMs = now
            }
            trimSkipsLocked()
        }
        writer.markSkipsDirty()
        enqueueSave()
    }

    /** E3：与 [recordAsync] 对称——上屏后排队记跳过，不在点选路径上做文件 IO。 */
    fun recordSkipAsync(code: String, word: String) {
        executor.execute { runCatching { recordSkip(code, word) } }
    }

    /** E3：跳过带来的负加成，区间 `-0.5..0.0`。 */
    fun skipPenalty(code: String, word: String): Double {
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return 0.0
        val normalizedWord = cleanWord(word) ?: return 0.0
        ensureLoaded()
        val count = synchronized(lock) { activeSkips(skips[Key(normalizedCode, normalizedWord)], clock()) }
        if (count <= SKIP_FREE_PASSES) return 0.0
        return (-SKIP_PENALTY_STEP * (count - SKIP_FREE_PASSES)).coerceAtLeast(-MAX_SKIP_PENALTY)
    }

    /** E3：当前累计的连续跳过次数（调试与测试用）。 */
    fun skipCount(code: String, word: String): Int {
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return 0
        val normalizedWord = cleanWord(word) ?: return 0
        ensureLoaded()
        return synchronized(lock) { activeSkips(skips[Key(normalizedCode, normalizedWord)], clock()) }
    }

    /** E3：跳过表当前行数，用于验证 [MAX_SKIP_ROWS] 的容量上限（调试与测试用）。 */
    fun skipRowCount(): Int {
        ensureLoaded()
        return synchronized(lock) { skips.size }
    }

    /** E3：选中后清零一格跳过计数；返回是否真的删掉了行。 */
    private fun clearSkipLocked(key: Key): Boolean = skips.remove(key) != null

    /** Starts the lazy load on the writer thread so the first tap does not pay for it. */
    private val preloadQueued = AtomicBoolean()
    fun preload() {
        if (ready || !preloadQueued.compareAndSet(false, true)) return
        executor.execute {
            try { runCatching { ensureLoaded() } } finally { preloadQueued.set(false) }
        }
    }

    /** Nine-key queries require both the usage/skip table and the optional personal memory. */
    fun isReadyForNineKey(): Boolean = nineKeyReady

    /** Runs at most once per keyboard attach, never once per candidate. */
    fun preloadForNineKey(onReady: () -> Unit) {
        if (nineKeyReady) {
            onReady()
            return
        }
        executor.execute {
            runCatching {
                if (!ensureLoaded()) return@runCatching
                memory?.preloadBlocking()
                nineKeyReady = true
                onReady()
            }
        }
    }

    /** Additive boost (0.0..2.0) for [word] when the current input code is [code]. */
    fun boost(word: String, code: String, nowMs: Long = clock()): Double {
        val normalizedWord = cleanWord(word) ?: return 0.0
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return 0.0
        ensureLoaded()
        // Keep the exact same math as [boostsFor]; the single-word case is just a one-element list.
        val rankerBoost = boostsFor(listOf(normalizedWord), normalizedCode, nowMs)[0]
        return withMemoryBoost(normalizedWord, rankerBoost, nowMs)
    }

    /** 二.2: adds the three-layer memory boost on top of the `usage.tsv` boost. */
    private fun withMemoryBoost(word: String, base: Double, now: Long): Double {
        val mem = memory ?: return base
        val extra = runCatching { mem.boost(currentPackage, word, now) }.getOrDefault(0.0)
        if (extra <= 0.0) return base
        return (base + extra).coerceIn(0.0, MAX_BOOST)
    }

    /** Reorders [candidates] (already decoded for [code]) by learned boost. */
    fun reorder(candidates: List<String>, code: String, baseScores: List<Double>? = null): List<String> {
        if (candidates.size <= 1) return candidates
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return candidates
        // S6/R1: never block a keystroke on the first lazy load. The strip keeps its engine order
        // for this frame, and the load continues on the writer thread for the next render.
        if (!ready) {
            preload()
            return candidates
        }
        val now = clock()
        val boosts = boostsFor(candidates, normalizedCode, now)
        // 二.2: fold the per-app memory in before sorting, so ranking and [boost] agree.
        if (memory != null) {
            for (index in candidates.indices) {
                boosts[index] = withMemoryBoost(candidates[index], boosts[index], now)
            }
        }
        return LearnedCandidateScoring.order(candidates, boosts, baseScores)
    }

    private fun boostsFor(candidates: List<String>, code: String, now: Long): DoubleArray {
        val batch = LearnedCandidateScoring.Batch(candidates)
        synchronized(lock) { batch.collect(index, code) }
        return batch.boosts()
    }

    /** Normalizes an input code: trims and lower-cases it. Callers pass the result back in. */
    fun codeOf(raw: String?): String = raw?.trim()?.takeUnless { code ->
        code.any { it == '\t' || it == '\r' || it == '\n' }
    }?.lowercase(Locale.ROOT) ?: ""

    /** Whole-run learned words recorded under [code] (letters or digits), most used first. */
    // Read only loaded buckets. A full-spelling selection helps its verified initials,
    // but never writes another row or inflates backup / undo counters.
    internal fun learnedInitials(
        code: String, readings: List<Pair<String, String>>, excluded: Set<String>
    ): List<String> {
        if (!isReadyForNineKey() || readings.isEmpty()) return emptyList()
        return readingsIndex.learnedInitials(code, readings, excluded)
    }

    internal fun selectionSlots(code: String, eligible: (String) -> Boolean = { true }): SelectionSlots? {
        if (!ready || code.isBlank()) return null
        return synchronized(lock) {
            val keys = index.keysFor(codeOf(code)) ?: return@synchronized null
            LearnedCandidateScoring.selectionSlots(keys, rows, clock(), eligible)
        }
    }

    /** A single exploratory tap must not permanently outrank a common complete spelling. */
    fun repeatedSelection(code: String, candidates: List<String>): String? {
        if (!isReadyForNineKey()) return null
        return confirmedSpelling(code, candidates)
    }

    // The alphabetic strip needs only the usage table, not the nine-key memory preload.
    internal fun confirmedSpelling(code: String, candidates: List<String>): String? {
        if (!ready || candidates.isEmpty()) return null
        return readingsIndex.confirmedSpelling(codeOf(code), candidates)
    }

    internal val usageReady get() = ready

    /** Background only. A writer may already be inside the synchronized load. */
    internal fun awaitUsageLoaded() {
        if (!ready) synchronized(lock) { ensureLoaded() }
    }

    fun wordsForCode(code: String, limit: Int = 8): List<String> {
        if (limit <= 0) return emptyList()
        val normalized = codeOf(code)
        if (normalized.isEmpty()) return emptyList()
        ensureLoaded()
        return readingsIndex.wordsForCode(normalized, limit)
    }

    /** Snapshot of the in-memory table (debugging and tests). */
    fun entries(): List<Entry> {
        ensureLoaded()
        val result = synchronized(lock) {
            rows.map { (key, row) -> Entry(key.code, key.word, row.count, row.lastUsedMs) }
        }
        return result
    }

    internal class BackupSnapshot(val choices: List<StoredChoice>, val skips: String) {
        val entries get() = choices.map { Entry(it.key.code, it.key.word, it.count, it.used) }
        val usage get() = buildString { choices.forEach { it.usage(this) } }
        val selections get() = buildString { choices.forEach { it.selection(this) } }
    }

    /** Detach just one list of immutable values under the keyboard lock. Encode off the lock. */
    internal fun backupSnapshot(): BackupSnapshot {
        requireLoaded()
        val (choices, passes) = synchronized(lock) {
            val now = clock()
            rows.mapTo(ArrayList(rows.size)) { (k, v) -> StoredChoice(k, v) } to
                skips.filterValues { activeSkips(it, now) > 0 }.mapValues { (_, v) -> SkipRow(v.skips, v.lastAtMs) }
        }
        choices.sortWith(compareByDescending<StoredChoice> { it.used }.thenBy { it.key.code }.thenBy { it.key.word })
        return BackupSnapshot(choices, LearningTableCodec.serializeSkips(passes))
    }

    internal fun mergeFeedback(feedback: RankingFeedback): Int {
        requireLoaded()
        var changed = 0
        synchronized(lock) {
            for ((key, tap) in feedback.selections) {
                val row = rows[key] ?: continue
                if (row.lastUsedMs > tap.used || row.lastTapMs > tap.at) continue
                if (row.taps >= tap.count && row.lastTapMs == tap.at) continue
                if (setTapsLocked(key, row, maxOf(row.taps, tap.count), tap.at)) {
                    journal?.touch(key)
                    changed++
                }
            }
            val now = clock()
            for ((key, pass) in feedback.skips) {
                if (pass.lastAtMs > now || activeSkips(pass, now) == 0) continue
                if ((rows[key]?.lastTapMs ?: -1) >= pass.lastAtMs) continue
                val current = skips[key]
                if (current != null && current.lastAtMs >= pass.lastAtMs) continue
                skips[key] = SkipRow(pass.skips, pass.lastAtMs)
                writer.markSkipsDirty()
                changed++
            }
            trimSkipsLocked()
        }
        if (changed > 0) enqueueSave()
        return changed
    }

    /** Serializes the current table (the on-disk TSV format) for a backup payload. */
    fun exportTsv(): String {
        requireLoaded()
        return LearningTableCodec.serialize(synchronized(lock) { writer.copyUsageLocked() })
    }

    /** Keep the highest recorded count when merging overlapping backups. */
    fun merge(entries: List<Entry>) = mergeUsage(entries, sum = false)

    /** Add counts only for an explicitly additive restore. */
    fun mergeSummed(entries: List<Entry>) = mergeUsage(entries, sum = true)

    private fun mergeUsage(entries: List<Entry>, sum: Boolean): Int {
        requireLoaded()
        val changed = synchronized(lock) {
            val count = RankingRows.merge(index, entries, sum, ::codeOf)
            if (count > 0) journal?.rewriteAll()
            trimToLimitLocked()
            count
        }
        if (changed > 0) enqueueSave()
        return changed
    }

    /** Replaces the live table for backup overwrite. Duplicate rows keep the larger count. */
    fun replaceAll(entries: List<Entry>): Int = applyEntryEdits(entries, null)

    /** Applies absolute counts and deletions only to the selected dictionary pairs. */
    internal fun editPersonalDictionary(entries: List<Entry>, forget: Set<Pair<String, String>>) =
        applyEntryEdits(entries, forget)

    private fun applyEntryEdits(entries: List<Entry>, forget: Set<Pair<String, String>>?): Int {
        requireLoaded()
        val added = synchronized(lock) {
            journal?.rewriteAll()
            val count = RankingRows.edit(index, entries, forget, ignoredPasses, ::codeOf)
            trimToLimitLocked()
            count
        }
        writer.markDirty()
        flush()
        return added
    }

    /** Alias snapshot for B3: words present in both the letter-code and digit-code pools. */
    fun aliases(): List<LearningRecords.Alias> = LearningRecords.aliases(entries())

    /** Wait for queued learning events as well as any scheduled save. */
    fun flush() {
        runCatching { writer.flushTask().get(5, TimeUnit.SECONDS) }
    }

    /** Imports must not report success when a read, replacement or sync failed. */
    internal fun flushChecked() {
        if (!writer.flushTask().get()) throw IOException("Could not persist ranking records")
    }

    /** Replay mutations in order, with their original timestamps, after a transient read error. */
    private fun applyOrDefer(update: () -> Unit) {
        synchronized(lock) {
            if (ensureLoaded()) update() else {
                beforeLoad.add(update)
                writer.markDirty()
            }
        }
    }

    internal fun requireLoaded() {
        if (!ensureLoaded()) throw IOException("Cannot read ranking records")
    }

    private fun ensureLoaded(): Boolean {
        if (ready) return true
        synchronized(lock) {
            if (ready) return true
            try {
                RankingStorage.load(storage, skipStorage, selectionStorage, index, skips,
                    ::codeOf, ::trimSkipsLocked) { key, row, taps, at -> setTapsLocked(key, row, taps, at) }
                journal?.replay(index, skips) { key, row, count, at -> setTapsLocked(key, row, count, at) }
                trimToLimitLocked()
            } catch (_: Exception) {
                // Never publish a partial read. A retry starts with a clean index, not double counts.
                index.clear()
                skips.clear()
                journal?.reset()
                return false
            }
            beforeLoad.forEach { it() }
            beforeLoad.clear()
            ready = true
            return true
        }
    }

    private fun trimToLimitLocked() {
        val excess = rows.size - maxRows
        if (excess <= 0) return
        // One sort instead of minBy per eviction: loading a large file used to be O(n²) on the
        // caller thread.
        rows.entries
            .sortedBy { it.value.lastUsedMs }
            .take(excess)
            .forEach { journal?.touch(it.key); index.removeRowLocked(it.key) }
    }

    /** E3: 跳过表容量上限 [MAX_SKIP_ROWS]，超了先丢「跳得最少」的行（同分丢更早的）。 */
    private fun trimSkipsLocked() {
        val excess = skips.size - MAX_SKIP_ROWS
        if (excess <= 0) return
        skips.entries
            .sortedWith(compareBy<Map.Entry<Key, SkipRow>> { it.value.skips }.thenBy { it.value.lastAtMs })
            .take(excess)
            .forEach { skips.remove(it.key) }
    }

    companion object {
        /** Backup safety budgets only. Live learning never evicts rows based on these limits. */
        internal const val MAX_IMPORT_BYTES = 128 * 1024 * 1024
        internal const val MAX_IMPORT_ROWS = 1_000_000
        private const val PASS_CACHE_LIMIT = 8000

        /** E3: 前几次跳过算噪声，不扣分。 */
        const val SKIP_FREE_PASSES = 2
        private const val SKIP_EXPIRY_MS = 30L * 86_400_000L

        /** E3: 超过 [SKIP_FREE_PASSES] 后，每多跳一次扣这么多权重。 */
        const val SKIP_PENALTY_STEP = 0.1

        /** E3: 跳过惩罚的下限（第 7 次起触底）。 */
        const val MAX_SKIP_PENALTY = 0.5

        /** E3: `skips.tsv` 最多保留的行数；超了按 skips 升序淘汰。 */
        const val MAX_SKIP_ROWS = 2000

        /** B4: passes over the same visible candidate before its weight is halved once. */
        const val IGNORE_PASSES_BEFORE_COOLDOWN = 3

        /** 二.3: a committed-then-deleted word loses this much weight (more than one SELECT). */
        const val DELETE_AFTER_COMMIT_WEIGHT = 1.5

        /** 二.3: switching away with the composition unfinished costs this much weight. */
        const val SWITCHED_WEIGHT = 1.0

        /** Parses a backup `usage.tsv` payload without touching the live table. */
        fun parseBackup(tsv: String): List<Entry>? {
            if (tsv.isEmpty()) return emptyList()
            if (tsv.length > MAX_IMPORT_BYTES) return null
            return parseBackup(tsv.lineSequence())
        }

        internal fun parseBackup(lines: Sequence<String>) = RankingStorage.parseBackup(lines)

        /** 257: idle window that batches a burst of record() calls into one file write. */
        const val WRITE_BATCH_DELAY_MS = 500L

        /** 257: hard cap of records per file write, bounding the unsaved window on busy devices. */
        const val WRITE_BATCH_SIZE = 20

        /** A single selection may never boost more than this. */
        const val SINGLE_USE_MAX_BOOST = 0.6

        /** Absolute boost cap. */
        const val MAX_BOOST = 2.0

        @Volatile
        private var shared: UserCandidateRanker? = null

        /** Process-wide instance backed by `filesDir/user-ranking/usage.tsv`. */
        fun get(context: Context): UserCandidateRanker {
            shared?.let { return it }
            synchronized(this) {
                shared?.let { return it }
                val dir = File(context.filesDir, "user-ranking")
                val memory = runCatching { LearningMemory.get(context) }.getOrNull()
                return UserCandidateRanker(
                    FileStorage(File(dir, "usage.tsv"), ::replaceLearningFile),
                    // E3: 跳过计数与 usage 同目录、独立文件，互不干扰。
                    skipStorage = FileStorage(File(dir, "skips.tsv"), ::replaceLearningFile),
                    selectionStorage = FileStorage(File(dir, "selections.tsv"), ::replaceLearningFile),
                ).also { ranker ->
                    ranker.attachMemory(memory)
                    shared = ranker
                }
            }
        }
    }
}
