/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.style.StyleProfileStore
import android.content.Context
import java.io.File
import java.io.IOException
import java.util.Locale
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.SkipRow
import org.fcitx.fcitx5.android.data.ranking.LearningTableCodec.cleanWord
import org.fcitx.fcitx5.android.input.candidates.MathSymbolSuggestions
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.fcitx.fcitx5.android.data.ranking.LearnedCandidateScoring.SelectionSlots

/**
 * R1: per-user candidate boosting core.
 *
 * Records which candidate was actually committed for a given input code, and turns that history
 * into a small additive boost used to reorder the candidate list. Only the same code and its
 * prefix family are affected, so typing one word never reorders unrelated candidates.
 *
 * Design notes:
 * - Storage is a plain TSV file (`filesDir/user-ranking/usage.tsv`), loaded lazily on first use.
 *   Rows are `code \t word \t count \t lastUsedMs`. Malformed rows are skipped, duplicates merged.
 * - The in-memory map is the source of truth. Mutations happen on the caller thread (normally the
 *   main thread); disk writes are serialized on a single-thread executor and atomically replace
 *   a bounded set of changes via a temporary file + rename (see [RankingJournal]).
 * - Frequency is retained across sessions, and a single selection is capped
 *   so it can never jump a candidate by more than [SINGLE_USE_MAX_BOOST] (0.6).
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
    /**
     * E3：跳过计数落盘用的第二份存储（`filesDir/user-ranking/skips.tsv`）。
     *
     * 与 [storage]（`usage.tsv`）分开存，是因为两者语义不同：`usage.tsv` 记「选过多少次」，
     * 这里记「连续几次没选」。[skipStorage] 为 null 时计数只留在内存里，测试与老调用方的
     * 单文件行为完全不变。
     */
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

    /**
     * E3：连续被跳过（同码下出现过、但用户选了别的词）的次数。
     *
     * 刻意不并入 [rows] 的 `count`：那个数是「选过多少次」的正反馈，混进负数就再也分不清
     * `+1 选中` 与 `-1 跳过`，衰减与 clamp 也会互相打架。跳过是独立的一维信号，
     * 由 [skipPenalty] 换算成 -0.5..0 的加性惩罚。
     */

    private fun activeSkips(row: SkipRow?, now: Long): Int =
        if (row == null || now - row.lastAtMs >= SKIP_EXPIRY_MS) 0 else row.skips

    private val skips = LinkedHashMap<Key, SkipRow>()

    /** E3: true when [skips] changed and `skips.tsv` needs to be rewritten. */
    private val skipsDirty = AtomicBoolean(false)

    /**
     * 257: R1 写入合批。原来每次 record 都立刻排队整文件重写；现在 500ms 空闲窗口内合并，
     * 或攒够 [WRITE_BATCH_SIZE] 条立即 flush，避免一次输入（点选/自动上屏/撤销）触发多次
     * 盘写。
     */
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "user-candidate-ranking").apply { isDaemon = true }
    }
    private var pendingRecords = 0
    private var writeToken: Any? = null
    private val dirty = AtomicBoolean(false)

    /** True only after the lazy load finished and [rows] is safe to read without waiting. */
    @Volatile
    private var ready = false

    @Volatile
    private var nineKeyReady = false

    /**
     * 二.2/三.4: optional three-layer memory (session / per-app bucket / long term).
     *
     * Null by default, which keeps every legacy behaviour byte-for-byte identical: [record],
     * [noteSelected], [notePassedOver], [noteDeletedAfterCommit], [noteSwitched] and the two
     * boost paths only touch this field when the engine has called [attachMemory].
     */
    @Volatile
    private var memory: LearningMemory? = null

    /**
     * Package name of the app that owns the current input session, used as the memory bucket key.
     *
     * The engine sets it from `currentInputEditorInfo?.packageName` (via [setCurrentPackage]);
     * anything blank falls back to [LearningMemory.DEFAULT_PACKAGE] so words typed before the
     * editor info is known still land in a stable bucket.
     */
    @Volatile
    private var currentPackage: String = LearningMemory.DEFAULT_PACKAGE

    /**
     * Records a usage event for [word] under the normalized input [code].
     *
     * Blank or otherwise unusable values are ignored. The in-memory state is updated immediately;
     * the disk write is queued on the writer thread.
     */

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
            // 字面事件先按用户实际选择的码入库。 +  与  +  在结构上
            // 完全一样（单字 + 多音节码），无法在 record 时区分「前半截」还是「整串选单字」，
            // 所以两条路都留：字面事件照常写，半截提交另存一份，补齐时再补一条整词，
            // 任一假设不成立都不会丢数据。
            applyRecordLocked(primary, kind, now)
            if (kind == Kind.SELECT) {
                rows[primary]?.let { row ->
                    setTapsLocked(primary, row, minOf(255, row.taps + 1), now, operator)
                }
            }
            if (joined != null) {
                cleanWord(joined.word)?.let { applyRecordLocked(Key(joined.code, it), kind, now) }
            }
            // B3: write the same event under the other layout's code, so a later `97` query
            // sees a word learned as `xs` (and vice versa when the keyboard supplies the
            // pinyin alias for a digit code). Weight is the same on both rows; ranking uses
            // max, never the sum, so this cannot double a single selection.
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
                if (cleared) skipsDirty.set(true)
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

    /**
     * 二.2: enables the three-layer memory bridge.
     *
     * Passing null (the default state) restores the legacy single-file behaviour. Wiring code
     * should call this once from `UserCandidateRanker.get(context)`-adjacent setup and then keep
     * [setCurrentPackage] in sync with the current input session.
     */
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

    /**
     * Queues [record] on the ranking writer thread.
     *
     * The IME calls this after the text has been handed to the editor, so the lazy file load and
     * the trim scan can never sit between a candidate tap and `commitText`. [alias] is the
     * cross-layout code (letters ↔ digits) required by B3.
     */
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

    /**
     * 二.3：候选停留在首屏却被用户划过。
     *
     * 与 [noteIgnored] 是同一套三振计数；单独留一个名字，是为了让 [LearningPipeline] 的四类
     * 信号和 UI 的“划过”一一对应，读代码时不用猜。
     */
    fun notePassedOver(word: String, code: String, pkg: String? = null) = noteIgnored(word, code, pkg)

    /**
     * 二.3：上屏之后又把这个词删掉。
     *
     * 一次扣 [deletedAfterCommitWeight]（默认 1.5），比一次点选的 +1.0 更重，所以“选了又删”
     * 净效果是降权；扣到 0 以下直接删行，下次回到引擎默认顺序。
     */
    fun noteDeletedAfterCommit(word: String, code: String, pkg: String? = null) {
        applyPenalty(word, code, deletedAfterCommitWeight, deleted = true)
        val cleaned = cleanWord(word) ?: return
        memory?.let { mem -> runCatching { mem.noteDeleted(bucket(pkg), cleaned) } }
    }

    /**
     * 二.3：用户切走输入法或收起键盘，拼音串还没上屏。
     *
     * 这类负样本比“划过”更强——用户放弃了整个候选列表，所以默认一次扣 1.0，
     * 并清掉它之前累计的划过计数。
     */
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

    /**
     * E3：记一次「跳过」——同一个码下这个词出现过，用户却选了别的。
     *
     * 与 [record] 对称，但写入的是独立的 [skips] 表（落盘到 `skips.tsv`），不动 `usage.tsv`
     * 的 count。计数是「连续」的：同码下 [record] 选中该词时清零（见 [record]）。
     *
     * @param code 当前输入码（与 [record] 同一个码，大小写/空白会被归一）
     * @param word 被跳过的候选词
     * @param now 事件时间，用于持久化排序与淘汰，不参与惩罚曲线
     */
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
        skipsDirty.set(true)
        enqueueSave()
    }

    /** E3：与 [recordAsync] 对称——上屏后排队记跳过，不在点选路径上做文件 IO。 */
    fun recordSkipAsync(code: String, word: String) {
        executor.execute { runCatching { recordSkip(code, word) } }
    }

    /**
     * E3：跳过带来的负加成，区间 `-0.5..0.0`。
     *
     * 曲线：跳过 1–2 次不计（[SKIP_FREE_PASSES]），第 3 次起按
     * `-0.1 × (skips - 2)` 线性增长（[SKIP_PENALTY_STEP]），到第 7 次触底 -0.5
     * （[MAX_SKIP_PENALTY]）。和 [boost] 相加后仍落在 `-0.5..MAX_BOOST`：
     * [boost] 本身被 clamp 在 `0..MAX_BOOST`，所以上界不会越。
     */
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
    fun preload() {
        if (ready) return
        executor.execute { runCatching { ensureLoaded() } }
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

    /**
     * Additive boost (0.0..2.0) for [word] when the current input code is [code].
     *
     * Rows for the same code and for prefix-related codes (one is a prefix of the other) are
     * summed; everything else is ignored.
     */
    fun boost(word: String, code: String, nowMs: Long = clock()): Double {
        val normalizedWord = cleanWord(word) ?: return 0.0
        val normalizedCode = codeOf(code)
        if (normalizedCode.isEmpty()) return 0.0
        ensureLoaded()
        // Keep the exact same math as [boostsFor]; the single-word case is just a one-element list.
        val rankerBoost = boostsFor(listOf(normalizedWord), normalizedCode, nowMs)[0]
        return withMemoryBoost(normalizedWord, rankerBoost, nowMs)
    }

    /**
     * 二.2: adds the three-layer memory boost on top of the `usage.tsv` boost.
     *
     * The two stores answer different questions — `usage.tsv` is "how often did I type this
     * under this code", the memory is "how often did I use this in this app lately" — so the
     * contribution is additive and then clamped to [MAX_BOOST], exactly like a single-store
     * boost would be. With no memory attached (the default) this is a no-op passthrough.
     */
    private fun withMemoryBoost(word: String, base: Double, now: Long): Double {
        val mem = memory ?: return base
        val extra = runCatching { mem.boost(currentPackage, word, now) }.getOrDefault(0.0)
        if (extra <= 0.0) return base
        return (base + extra).coerceIn(0.0, MAX_BOOST)
    }

    /**
     * Reorders [candidates] (already decoded for [code]) by learned boost.
     *
     * With [baseScores] the result is sorted by `base + boost`. Without base scores the sort is
     * tiered on the boost (0.25 buckets) and stable: equal tiers keep their original order.
     * A blank code leaves the list untouched.
     */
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

    /**
     * Whole-run learned words recorded under [code] (letters or digits), most used first.
     *
     * 26 键整句候选拿它当第三路词源：用户在同一个键串上提交过整句时，这里能把它找回来。
     */
    // Read only loaded buckets. A full-spelling selection helps its verified initials,
    // but never writes another row or inflates backup / undo counters.
    internal fun learnedInitials(
        code: String, readings: List<Pair<String, String>>, excluded: Set<String>
    ): List<String> {
        if (!isReadyForNineKey() || readings.isEmpty()) return emptyList()
        val now = clock()
        val scored = HashMap<String, Double>()
        synchronized(lock) {
            fun weight(key: Key): Double {
                val row = rows[key] ?: return 0.0
                if (row.count < 2.0) return 0.0
                val ignored = activeSkips(skips[key], now)
                return row.count.coerceAtMost(24.0) / (1.0 + ignored * 0.25)
            }
            for ((word, full) in readings) {
                if (word in excluded) continue
                val direct = weight(Key(code, word)) + 0.55 * weight(Key(full, word))
                // Reuse real selections from other layouts only when no direct record
                // or explicit skip competes. Never count generated aliases twice.
                val score = if (direct == 0.0 && index.repeatedAcrossSpellings(word, now) &&
                    activeSkips(skips[Key(code, word)], now) == 0 &&
                    activeSkips(skips[Key(full, word)], now) == 0) 0.75 else direct
                if (score >= 0.75 && score > (scored[word] ?: 0.0)) scored[word] = score
            }
        }
        // Keep enough alternatives for the expanded grid. The strip takes only its original three.
        return scored.keys.sortedWith(compareByDescending<String> { scored[it] }.thenBy { it }).take(8)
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
        val normalized = codeOf(code)
        return synchronized(lock) {
            val keys = index.keysFor(normalized) ?: return@synchronized null
            val now = clock()
            var best: String? = null
            var count = 0.0
            var latest = 0L
            for (key in keys) {
                val row = rows[key] ?: continue
                // Aggregate usage also contains imports, joined fragments and aliases.
                // Only real repeated choices may lock out full readings.
                if (row.taps < 2 || key.word !in candidates) continue
                val score = row.count / (1.0 + activeSkips(skips[key], now) * 0.25)
                if (score < 1.5 || score < count) continue
                if (score > count || row.lastUsedMs > latest) {
                    best = key.word
                    count = score
                    latest = row.lastUsedMs
                }
            }
            best
        }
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
        return synchronized(lock) {
            val keys = index.keysFor(normalized) ?: return emptyList()
            val now = clock()
            keys.asSequence()
                .mapNotNull { key ->
                    val row = rows[key] ?: return@mapNotNull null
                    val score = row.count
                    if (score < 0.05) null else Triple(key.word, score, row.lastUsedMs)
                }
                .sortedWith(compareByDescending<Triple<String, Double, Long>> { it.second }
                    .thenByDescending { it.third })
                .map { it.first }
                .distinct()
                .take(limit)
                .toList()
        }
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

    // Capture both counters atomically. Sort and encode outside the keystroke lock.
    private fun copyUsageLocked() = rows.mapValues { (_, row) ->
        Row(row.count, row.lastUsedMs, row.taps).also { it.lastTapMs = row.lastTapMs }
    }

    private fun serializeSelections(snapshot: Map<Key, Row>): String = buildString {
        for ((key, row) in snapshot) if (row.taps > 0) {
            append(key.code).append('\t').append(key.word).append('\t')
            append(row.taps).append('\t').append(row.lastUsedMs).append('\t').append(row.lastTapMs).append('\n')
        }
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
                skipsDirty.set(true)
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
        return LearningTableCodec.serialize(synchronized(lock) { copyUsageLocked() })
    }

    /** Merges a backup without lowering an existing count or moving its timestamp back. */
    fun merge(entries: List<Entry>): Int {
        requireLoaded()
        var changed = 0
        synchronized(lock) {
            for (entry in entries) {
                val code = codeOf(entry.code)
                val word = cleanWord(entry.word) ?: continue
                if (code.isEmpty() || !entry.count.isFinite() || entry.count <= 0.0 || entry.lastUsedMs < 0L) continue
                val key = Key(code, word)
                val row = rows[key]
                if (row == null) {
                    index.addRowLocked(key, Row(entry.count, entry.lastUsedMs))
                    changed++
                } else {
                    val count = maxOf(row.count, entry.count)
                    val lastUsed = maxOf(row.lastUsedMs, entry.lastUsedMs)
                    if (count != row.count || lastUsed != row.lastUsedMs) {
                        row.count = count
                        row.lastUsedMs = lastUsed
                        changed++
                    }
                }
            }
            if (changed > 0) journal?.rewriteAll()
            trimToLimitLocked()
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
        var added = 0
        synchronized(lock) {
            journal?.rewriteAll()
            if (forget == null) {
                index.clear()

                ignoredPasses.clear()
            } else forget.forEach { (code, word) ->
                val key = Key(codeOf(code), cleanWord(word) ?: return@forEach)
                index.removeRowLocked(key)
                ignoredPasses.remove(key)
            }
            for (entry in entries) {
                val code = codeOf(entry.code)
                val word = cleanWord(entry.word) ?: continue
                if (code.isEmpty() || !entry.count.isFinite() || entry.count <= 0.0 || entry.lastUsedMs < 0L) continue
                val key = Key(code, word)
                if (forget != null) ignoredPasses.remove(key)
                val existing = rows[key]
                if (existing == null) {
                    index.addRowLocked(key, Row(entry.count, entry.lastUsedMs))
                    added++
                } else {
                    existing.count = if (forget == null) maxOf(existing.count, entry.count) else entry.count
                    existing.lastUsedMs = if (forget == null) maxOf(existing.lastUsedMs, entry.lastUsedMs) else entry.lastUsedMs
                }
            }
            trimToLimitLocked()
        }
        dirty.set(true)
        flush()
        return added
    }

    /** G1 restore adds bounded counts and keeps the newer timestamp. */
    fun mergeSummed(entries: List<Entry>): Int {
        requireLoaded()
        var changed = 0
        synchronized(lock) {
            for (entry in entries) {
                val code = codeOf(entry.code)
                val word = cleanWord(entry.word) ?: continue
                if (code.isEmpty() || !entry.count.isFinite() || entry.count <= 0.0 || entry.lastUsedMs < 0L) continue
                val key = Key(code, word)
                val row = rows[key]
                if (row == null) {
                    index.addRowLocked(key, Row(entry.count.coerceAtMost(LearningRecords.MAX_COUNT), entry.lastUsedMs))
                    changed++
                } else {
                    val count = (row.count + entry.count).coerceAtMost(LearningRecords.MAX_COUNT)
                    val lastUsed = maxOf(row.lastUsedMs, entry.lastUsedMs)
                    if (count != row.count || lastUsed != row.lastUsedMs) {
                        row.count = count
                        row.lastUsedMs = lastUsed
                        changed++
                    }
                }
            }
            if (changed > 0) journal?.rewriteAll()
            trimToLimitLocked()
        }
        if (changed > 0) enqueueSave()
        return changed
    }

    /**
     * Alias snapshot for B3: words present in both the letter-code and digit-code pools.
     * This is the storage-side half of cross-layout learning; ranking still keys on the
     * active code until the keyboard layer consults aliases.
     */
    fun aliases(): List<LearningRecords.Alias> = LearningRecords.aliases(entries())

    /** Wait for queued learning events as well as any scheduled save. */
    fun flush() {
        runCatching { flushTask().get(5, TimeUnit.SECONDS) }
    }

    /** Imports must not report success when a read, replacement or sync failed. */
    internal fun flushChecked() {
        if (!flushTask().get()) throw IOException("Could not persist ranking records")
    }

    private fun flushTask() = executor.submit<Boolean> {
        synchronized(lock) {
            writeToken = null
            pendingRecords = 0
        }
        ensureLoaded() && flushPendingNow()
    }

    /** Replay mutations in order, with their original timestamps, after a transient read error. */
    private fun applyOrDefer(update: () -> Unit) {
        synchronized(lock) {
            if (ensureLoaded()) update() else {
                beforeLoad.add(update)
                dirty.set(true)
            }
        }
    }

    internal fun requireLoaded() {
        if (!ensureLoaded()) throw IOException("Cannot read ranking records")
    }

    private fun Storage.forEachLine(block: (String) -> Unit) {
        if (this is FileStorage) disk.forEachLine(block) else read()?.lineSequence()?.forEach(block)
    }

    private fun ensureLoaded(): Boolean {
        if (ready) return true
        synchronized(lock) {
            if (ready) return true
            try {
                storage.forEachLine { line ->
                    val (key, row) = LearningTableCodec.parse(line) ?: return@forEachLine
                    val existing = rows[key]
                    if (existing == null) index.addRowLocked(key, row) else {
                        existing.count += row.count
                        existing.lastUsedMs = maxOf(existing.lastUsedMs, row.lastUsedMs)
                    }
                }
                loadSkipsLocked()
                // A stale sidecar must never resurrect a removed or replaced usage row.
                selectionStorage?.forEachLine { line ->
                    val columns = line.split('\t')
                    if (columns.size !in 4..5) return@forEachLine
                    val key = Key(columns[0], columns[1])
                    val row = rows[key] ?: return@forEachLine
                    if (columns[3].toLongOrNull() != row.lastUsedMs) return@forEachLine
                    val at = if (columns.size == 4) row.lastUsedMs else columns[4].toLongOrNull() ?: return@forEachLine
                    val taps = columns[2].toIntOrNull()?.takeIf { it in 1..255 } ?: return@forEachLine
                    if (at >= 0) setTapsLocked(key, row, taps, at)
                }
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

    /** E3: loads `skips.tsv` (`code \t word \t skips \t lastAtMs`). Malformed rows are skipped. */
    private fun loadSkipsLocked() {
        val raw = skipStorage?.read() ?: return
        for (line in raw.lineSequence()) {
            val trimmed = line.trimEnd('\r')
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split('\t')
            if (parts.size != 4) continue
            val code = codeOf(parts[0])
            val word = cleanWord(parts[1]) ?: continue
            val count = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val lastAt = parts[3].toLongOrNull()?.takeIf { it >= 0L } ?: continue
            if (code.isEmpty()) continue
            val key = Key(code, word)
            val existing = skips[key]
            if (existing == null) {
                skips[key] = SkipRow(count, lastAt)
            } else {
                existing.skips += count
                if (lastAt > existing.lastAtMs) existing.lastAtMs = lastAt
            }
        }
        trimSkipsLocked()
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

    /**
     * E3: 跳过表容量上限 [MAX_SKIP_ROWS]，超了先丢「跳得最少」的行（同分丢更早的）。
     *
     * 淘汰口径与 `usage.tsv` 刻意不同：跳过是负反馈，最该保留的是被跳得最多的那几个词，
     * 按 lastAtMs 淘汰会把「反复跳过的老词」丢掉、只留下刚跳一次的新词，惩罚就失效了。
     */
    private fun trimSkipsLocked() {
        val excess = skips.size - MAX_SKIP_ROWS
        if (excess <= 0) return
        skips.entries
            .sortedWith(compareBy<Map.Entry<Key, SkipRow>> { it.value.skips }.thenBy { it.value.lastAtMs })
            .take(excess)
            .forEach { skips.remove(it.key) }
    }

    /**
     * 257: 500ms 空闲窗口或攒够 [WRITE_BATCH_SIZE] 条记录时落盘。同一窗口内的多次 record
     * （点选 + 自动上屏 + 撤销）写入同一批。显式落盘后旧定时任务不得再触发重试。
     */
    private fun enqueueSave() {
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
        val selections = selectionStorage?.let { serializeSelections(snapshot) }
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

        /**
         * Parses a backup `usage.tsv` payload without touching the live table.
         *
         * Returns null when any non-blank line is malformed, so a damaged backup is rejected
         * instead of silently dropping records. Duplicate rows keep the larger count.
         */
        fun parseBackup(tsv: String): List<Entry>? {
            if (tsv.isEmpty()) return emptyList()
            if (tsv.length > MAX_IMPORT_BYTES) return null
            return parseBackup(tsv.lineSequence())
        }

        internal fun parseBackup(lines: Sequence<String>): List<Entry>? {
            val parsed = LinkedHashMap<Key, Entry>()
            for (line in lines) {
                val trimmed = line.trimEnd('\r')
                if (trimmed.isEmpty()) continue
                val (key, row) = LearningTableCodec.parse(trimmed) ?: return null
                val previous = parsed[key]
                parsed[key] = Entry(key.code, key.word, maxOf(previous?.count ?: 0.0, row.count),
                    maxOf(previous?.lastUsedMs ?: 0L, row.lastUsedMs))
                if (parsed.size > MAX_IMPORT_ROWS) return null
            }
            return parsed.values.toList()
        }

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

        /**
         * Process-wide instance backed by `filesDir/user-ranking/usage.tsv`.
         *
         * 二.2: the same instance is bridged to the three-layer [LearningMemory] (backed by
         * `filesDir/user-ranking/personal.tsv`), so every `record`/`note*` call mirrors into the
         * per-app bucket automatically. Engines that build their own ranker (tests, tools) keep
         * the legacy single-file behaviour until they call [attachMemory] themselves.
         */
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
