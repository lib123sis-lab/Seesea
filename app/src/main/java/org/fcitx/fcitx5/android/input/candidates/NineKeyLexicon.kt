/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.NineKeyPerf
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyPackStore
import timber.log.Timber
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Process-wide holder of the shipped nine-key tables (E1).
 *
 * Parsing `t9-index.txt` (over 200k keys) on the first key press used to be the worst case
 * of the typing path. [prewarm] moves that work to a background thread started from
 * `NineKeySentenceKeyboard.onAttach`, i.e. as soon as the keyboard is shown; the first digit then
 * only reads a `@Volatile` snapshot. If the load has not finished yet the strip simply stays
 * empty for that one key (the next key picks the tables up) instead of blocking the UI thread —
 * the load is a pure optimization, never a correctness dependency.
 *
 * 首键只等待音节、单字、表情、常用词、简拼、英文等基础表。后台第二分片
 * 加载 SLX1 全拼索引，第三分片补齐全量兜底表，分别通知监听器刷新。
 *
 * A missing/unreadable asset degrades to an empty table ([NineKeyTable.EMPTY]); the keyboard
 * keeps working and only loses the local candidates of that table.
 */
internal object NineKeyLexicon {

    class Snapshot internal constructor(
        val phrases: NineKeyTable,
        val index: NineKeyTable,
        val english: NineKeyTable,
        val abbrev: NineKeyTable,
        val full: NineKeyFull,
        val all: NineKeyAll,
        val shortHotwords: NineKeyTable = NineKeyTable.EMPTY,
        val rankedInitials: Map<String, List<PinyinAbbrevIndex.Entry>> = emptyMap(),
    ) {
        /** 259: 常驻堆估算（供日志/报告对比 index 分片与 full 分片的占比）。 */
        fun approximateBytes(): Long =
            phrases.approximateBytes() + index.approximateBytes() +
                english.approximateBytes() + abbrev.approximateBytes() +
                full.approximateBytes() + all.approximateBytes() + shortHotwords.approximateBytes() +
                rankedInitials.entries.sumOf { (key, words) ->
                    64L + 2L * key.length + words.sumOf { 48L + 2L * it.word.length }
                }
    }

    private val Empty =
        Snapshot(
            NineKeyTable.EMPTY, NineKeyTable.EMPTY, NineKeyTable.EMPTY,
            NineKeyTable.EMPTY, NineKeyFull.EMPTY, NineKeyAll.EMPTY
        )

    @Volatile
    private var snapshot: Snapshot? = null

    /** m03301: size+mtime stamp of `data/pinyin/customphrase` the current snapshot was built from. */
    @Volatile
    private var customPhraseStamp: Long = -1L

    /** 260: full 分片是否已经发布；index 分片发布后仍为 false。 */
    @Volatile
    private var fullReady = false

    /** 全量兜底表（t9-all）是否已经发布；前两个分片发布后仍为 false。 */
    @Volatile
    private var allReady = false

    private val loading = AtomicBoolean(false)

    /**
     * 任务三.5：每次 [clear]（安装/删除外置包后的 [reload]）自增。旧加载线程只在代数仍匹配时
     * 才发布快照/置位 ready 标志，否则它的结果属于上一个词库包，必须丢弃。
     */
    private val generation = AtomicInteger(0)

    /** P0: one-shot callbacks fired once the tables become available (main thread). */
    private val readyListeners = CopyOnWriteArrayList<() -> Unit>()

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Current tables, or `null` while the one-shot background load is still running. */
    fun current(): Snapshot? = snapshot

    /** 260/诊断：三个分片都发布了吗（测试与报告用）。 */
    fun isFullyLoaded(): Boolean = snapshot != null && fullReady && allReady

    /**
     * 卡顿整改：词库代数。按键路径上的预测缓存/读音缓存都按它失效——[clear]（安装或删除
     * 外置词库包后的 [reload]）之后，旧代数算出来的结果一律作废。
     */
    fun generation(): Int = generation.get()

    /**
     * P0: run [listener] as soon as the tables are ready. If they already are, the listener runs
     * synchronously, so a keyboard that shows up after the background load does not miss the
     * notification. The keyboard uses this to republish the local strip when the user typed a
     * digit during the load window (`57` used to stay empty for that reason).
     *
     * 260: 分片加载期间会先通知一次（index 可用），full 分片完成后会再通知一次，all 分片
     * 完成后再通知一次；[allReady] 之后才注册的监听器只同步调用一次，不再占用列表。
     */
    fun addReadyListener(listener: () -> Unit) {
        if (snapshot != null && allReady) {
            listener()
            return
        }
        readyListeners.addIfAbsent(listener)
        if (snapshot != null) listener()
    }

    fun removeReadyListener(listener: () -> Unit) {
        readyListeners.remove(listener)
    }

    private fun notifyReady() {
        if (readyListeners.isEmpty()) return
        val callbacks = ArrayList(readyListeners)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            callbacks.forEach { runCatching { it() } }
        } else {
            mainHandler.post { callbacks.forEach { runCatching { it() } } }
        }
    }

    /** S7: release the loaded tables so a later [prewarm] can rebuild them from assets. */
    fun clear() {
        generation.incrementAndGet()
        snapshot = null
        fullReady = false
        allReady = false
        loading.set(false)
    }

    /**
     * F2: TRIM_MEMORY hook. The small index/full tables stay resident (they are the first-key
     * path); only the t9-all bucket LRU and its fallback table are dropped, and both rebuild
     * lazily, so the snapshot stays valid and input keeps working.
     */
    fun trimMemory(pressure: Boolean = false) {
        val current = snapshot ?: return
        if (pressure) current.full.releaseReverseIndex()
        current.full.prefixCache.clear()
        current.full.prefixPairCache.clear()
        current.all.trimMemory()
    }

    /**
     * P2（只读）：桶形态诊断 —— 桶数、总词数、平均桶长、最大桶长。
     *
     * 「桶」= 一个数字键，桶长 = 该键下的词数。这几个数只用来回答一个问题：`t9-index`
     * （15 MB 文本）和 `t9-full`（6 MB 文本）这两张解析后常驻的词表，值不值得改成 mmap。
     * 只读快照，不建索引、不预解码、不在按键路径上；**[loadIndexShard]/[prewarm] 的加载
     * 路径一行未动**，表仍然全部从 assets 解析进堆。
     *
     * `all`（t9-all）本身已经是 `t9-all.t9a` 分片 + LRU 懒解码，所以只报它的桶数。
     */
    internal fun diagnostics(): String = diagnostics(snapshot)

    /** 便于单测注入快照；正常运行走无参重载。 */
    internal fun diagnostics(forDiagnostics: Snapshot?): String {
        val current = forDiagnostics ?: return "nine-key lexicon: not loaded"
        val tables = arrayOf(
            "index" to current.index.bucketStats(),
            "phrases" to current.phrases.bucketStats(),
            "english" to current.english.bucketStats(),
            "abbrev" to current.abbrev.bucketStats(),
            "full" to current.full.bucketStats(),
        )
        val total = NineKeyBucketStats.sum(tables.map { it.second })
        val out = StringBuilder(256)
        out.append("nine-key lexicon diagnostics")
            .append(" gen=").append(generation.get())
            .append(" fullReady=").append(fullReady)
            .append(" allReady=").append(allReady)
            .append('\n')
        for ((name, stats) in tables) {
            out.append(name.padEnd(8)).append(stats.describe()).append('\n')
        }
        out.append("total".padEnd(8)).append(total.describe()).append('\n')
        out.append("all".padEnd(8))
            .append("buckets=").append(current.all.size)
            .append(" words=n/a (lazy t9a shards)")
        return out.toString()
    }

    /**
     * Start the one-shot load if it has not started yet. Idempotent and safe to call from every
     * keyboard instance; the application context is touched only inside the worker thread, so no
     * `Context` (and no `View`) is retained by this object.
     */
    fun prewarm(context: Context) {
        // m03301: the user edits `data/pinyin/customphrase` in settings while this process keeps
        // its snapshot alive. Without this stamp the nine-key table stayed the one parsed at
        // start-up and newly added phrases never appeared.
        val phraseStamp = run {
            val appContext = context.applicationContext ?: context
            val file = File(
                appContext.getExternalFilesDir(null) ?: appContext.filesDir,
                "data/pinyin/customphrase"
            )
            (file.length() shl 20) xor file.lastModified()
        }
        if (phraseStamp != customPhraseStamp) {
            customPhraseStamp = phraseStamp
            if (snapshot != null) clear()
        }
        if (isFullyLoaded()) return
        if (!loading.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        val gen = generation.get()
        val worker = Thread({
            NineKeyPerf.attach(appContext)
            val startedAt = System.nanoTime()
            try {
                // ---- shard 1/3: index + the small tables the first key needs ----------------
                val indexStartedAt = System.nanoTime()
                val indexShard = NineKeyPerf.strictModeProbe("nine-key index shard") {
                    runCatching {
                        val syllables = NineKeySyllables.load(appContext)
                        NineKeyCharacters.load(appContext).warmRows(syllables)
                        // CommonPhrases may contend with the 26-key loader. Keep
                        // that wait off the input thread and behind single-key data.
                        runCatching { CommonPhrases.load(appContext) }
                        NineKeyEmoji.load(appContext)
                        loadIndexShard(appContext)
                    }.onFailure {
                        Timber.w(it, "Nine-key index shard could not be loaded")
                    }.getOrElse { Empty }
                }
                val indexMs = (System.nanoTime() - indexStartedAt) / 1_000_000L
                // 任务三.5：词库包被替换/删除后 generation 已变，本线程加载的是旧包，丢弃。
                if (generation.get() != gen) return@Thread
                snapshot = indexShard
                StartupTrace.mark("lexicon.indexReady")
                StartupTrace.mark("warmup.ninekeySnapshot")
                // Keep the interactive index first, then load the larger shards at background priority.
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                notifyReady()
                NineKeyPerf.record("ninekey.indexReady", indexMs)
                if (indexMs > NineKeyPerf.FIRST_KEY_BUDGET_MS) {
                    Timber.w(
                        "nine-key index shard took %dms (first-key target <= %dms)",
                        indexMs, NineKeyPerf.FIRST_KEY_BUDGET_MS
                    )
                }

                // Only this dedicated worker yields CPU for the two large fallback
                // shards. The first-key index has already been published.
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                // ---- shard 2/3: t9-full + word -> pinyin index ------------------------------
                val full = runCatching {
                    NineKeyPerf.strictModeProbe("nine-key full table") {
                        NineKeyPerf.timed("ninekey.fullLoad") {
                            loadFullShard(appContext).also { it.warmPinyinIndex() }
                        }
                    }
                }.onFailure {
                    Timber.w(it, "Nine-key full table could not be loaded")
                }.getOrElse { NineKeyFull.EMPTY }

                if (generation.get() == gen) {
                    snapshot = Snapshot(
                        indexShard.phrases, indexShard.index, indexShard.english,
                        indexShard.abbrev, full, indexShard.all, indexShard.shortHotwords, indexShard.rankedInitials
                    )
                    fullReady = true
                }
                notifyReady()

                // ---- shard 3/3: t9-all whole-dictionary fallback (方案二) ------------------
                // 只在前两张表都没有候选时才用到，但 8 MiB 的解析放在第三段，首键永远不等它。
                val allStartedAt = System.nanoTime()
                val all = runCatching {
                    NineKeyPerf.strictModeProbe("nine-key all table") {
                        loadAllShard(appContext, full)
                    }
                }.onFailure {
                    Timber.w(it, "Nine-key all-table fallback could not be loaded")
                }.getOrElse { NineKeyAll.EMPTY }
                if (generation.get() == gen) {
                    snapshot = Snapshot(
                        indexShard.phrases, indexShard.index, indexShard.english,
                        indexShard.abbrev, full, all, indexShard.shortHotwords, indexShard.rankedInitials
                    )
                    allReady = true
                    loading.set(false)
                }
                notifyReady()
                NineKeyPerf.record(
                    "ninekey.allReady",
                    (System.nanoTime() - allStartedAt) / 1_000_000L
                )

                val totalMs = (System.nanoTime() - startedAt) / 1_000_000L
                NineKeyPerf.record("ninekey.prewarmTotal", totalMs)
                Timber.d(
                    "nine-key tables ready in %dms (index %dms, %dKB)",
                    totalMs, indexMs, snapshot?.approximateBytes()?.div(1024) ?: 0L
                )
            } catch (error: Throwable) {
                // 线程没有上层 handler：OOM/意外的 RuntimeException 不能杀掉 IME 进程（251），
                // 也不能让 loading 永远为 true 把后续 prewarm 全部挡掉。
                Timber.w(error, "Nine-key lexicon prewarm failed")
                if (generation.get() == gen) loading.set(false)
            }
        }, "nine-key-lexicon")
        worker.isDaemon = true
        worker.start()
    }

    /**
     * PWR-3: synchronous load used by [NineKeyPrewarmJobService] when the device is charging and
     * idle. Returns `true` when the tables are ready afterwards and `false` when another load is
     * already in flight, in which case the job asks JobScheduler to run it again later instead of
     * racing the existing worker thread.
     */
    fun loadNow(context: Context): Boolean {
        if (isFullyLoaded()) return true
        if (!loading.compareAndSet(false, true)) return false
        val appContext = context.applicationContext ?: context
        val gen = generation.get()
        NineKeyPerf.attach(appContext)
        // 251: this synchronous variant is meant for the prewarm job service; if it ever runs on
        // the UI thread the log must say so instead of silently stalling a keystroke.
        NineKeyPerf.noteMainThreadWork("lexicon.loadNow")
        val startedAt = System.nanoTime()
        val indexShard = NineKeyPerf.strictModeProbe("nine-key index shard") {
            runCatching {
                val syllables = NineKeySyllables.load(appContext)
                NineKeyCharacters.load(appContext).warmRows(syllables)
                NineKeyEmoji.load(appContext)
                loadIndexShard(appContext)
            }.onFailure {
                Timber.w(it, "Nine-key index shard could not be loaded")
            }.getOrElse { Empty }
        }
        val full = runCatching {
            NineKeyPerf.strictModeProbe("nine-key full table") {
                loadFullShard(appContext).also { it.warmPinyinIndex() }
            }
        }.onFailure {
            Timber.w(it, "Nine-key full table could not be loaded")
        }.getOrElse { NineKeyFull.EMPTY }
        val all = runCatching {
            NineKeyPerf.strictModeProbe("nine-key all table") {
                loadAllShard(appContext, full)
            }
        }.onFailure {
            Timber.w(it, "Nine-key all-table fallback could not be loaded")
        }.getOrElse { NineKeyAll.EMPTY }
        if (generation.get() != gen) {
            // 任务三.5：加载期间词库包被替换/删除，本次结果作废（loading 已由新加载线程接管）。
            Timber.i("Nine-key loadNow discarded: tables were reset while loading")
            return false
        }
        snapshot = Snapshot(
            indexShard.phrases, indexShard.index, indexShard.english,
            indexShard.abbrev, full, all, indexShard.shortHotwords, indexShard.rankedInitials
        )
        fullReady = true
        allReady = true
        loading.set(false)
        notifyReady()
        val totalMs = (System.nanoTime() - startedAt) / 1_000_000L
        NineKeyPerf.record("ninekey.prewarmTotal", totalMs)
        return true
    }

    /**
     * 260 第一分片：首键路径需要的表。full/all 先放各自的 EMPTY，第二、三分片补齐后替换。
     */
    private fun loadIndexShard(context: Context): Snapshot = Snapshot(
        loadTable(context, "customphrase", NineKeyCandidateRules::parsePhrasesTable),
        loadCompactIndex(context),
        loadTable(context, "t9-en.txt", NineKeyCandidateRules::parseEnglishTable),
        loadAbbrevTable(context),
        NineKeyFull.EMPTY,
        NineKeyAll.EMPTY,
        loadShortHotwords(context),
        loadRankedInitials(context)
    )

    private fun loadRankedInitials(context: Context): Map<String, List<PinyinAbbrevIndex.Entry>> = runCatching {
        context.assets.open("ninekey/initials-ranked.tsv").bufferedReader().useLines(PinyinAbbrevIndex::parse)
    }.onFailure { Timber.w(it, "Nine-key ranked initials index could not be loaded") }
        .getOrElse { emptyMap() }

    private fun loadShortHotwords(context: Context): NineKeyTable = runCatching {
        context.assets.open("ninekey/t9-hotword-initials.tsv").bufferedReader().useLines {
            NineKeyCandidateRules.parseAbbrevTable(it)
        }
    }.onFailure { Timber.w(it, "Nine-key short hotword index could not be loaded") }
        .getOrElse { NineKeyTable.EMPTY }

    /** 第二分片加载编译后的全拼表。 */
    private fun loadFullShard(context: Context): NineKeyFull = NineKeyFull.load(context)

    /** 第三分片：全量兜底九键表。
     *
     * 从外置词库包（`ninekey-pack/v1`，设置页导入）或内置 assets 读取；外置包校验不过时
     * 自动回退内置。`full` 作为 t9a 桶损坏时的降级表传入（任务 C），保证任一坏桶都不会
     * 让九键候选整表变空。
     */
    private fun loadAllShard(context: Context, full: NineKeyFull): NineKeyAll =
        NineKeyAll.load(context, externalNineKeyDir(context), full)

    /**
     * 已安装且校验通过的外置九键包目录，没有则 null（回退内置 assets）。
     *
     * 只做尺寸/表头校验，不重算 25 MB 的 sha256；摘要校验发生在导入时，设置页可再手动全量校验。
     */
    internal fun externalNineKeyDir(context: Context): File? = runCatching {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        NineKeyPackStore.activeInstalled(NineKeyPackStore.packRoot(base))?.dir
    }.onFailure {
        Timber.w(it, "Nine-key external pack lookup failed, falling back to builtin assets")
    }.getOrNull()

    /**
     * 外置包导入/删除后重建词表：先 [clear] 再 [prewarm]，让下一次按键读到新表。
     * 调用方应在后台线程调用（[prewarm] 本身只做线程派发）。
     */
    fun reload(context: Context) {
        clear()
        prewarm(context)
    }

    /** Short abbreviations derived from bundled dictionary names (`97 -> 战双`). */
    private fun loadAbbrevTable(context: Context): NineKeyTable {
        val loaded = runCatching {
            context.assets.open("ninekey/t9-abbrev.tsv").bufferedReader().useLines { lines ->
                NineKeyCandidateRules.parseAbbrevTable(lines)
            }
        }
        loaded.onFailure { Timber.w(it, "Nine-key abbreviation table could not be loaded") }
        return loaded.getOrNull() ?: NineKeyTable.EMPTY
    }

    private fun loadCompactIndex(context: Context): NineKeyTable {
        val compact = runCatching {
            context.assets.open("usr/share/fcitx5/pinyin/t9-index.txt").use { input ->
                val bytes = ByteArray(input.available())
                java.io.DataInputStream(input).readFully(bytes)
                if (input.read() == -1) NineKeyTable.compactIndex(bytes) else null
            }
        }.onFailure { Timber.w(it, "Compact nine-key index unavailable") }.getOrNull()
        return compact ?: loadTable(context, "t9-index.txt", NineKeyCandidateRules::parseIndexTable)
    }

    private fun loadTable(
        context: Context,
        name: String,
        parse: (Sequence<String>) -> NineKeyTable
    ): NineKeyTable {
        // m03301: 拼音自定义短语在编辑页写的是 `data/pinyin/customphrase`（与 libime 共用），
        // 而九键此前只读内置 asset，用户在设置里新增的短语对九键完全不可见。这里把用户文件
        // 排在内置表之前并入，用户条目优先（同码同词去重由 NineKeyTable.of 负责）。
        if (name == "customphrase") return loadPhrases(context)
        val loaded = runCatching {
            context.assets.open("usr/share/fcitx5/pinyin/$name")
                .bufferedReader().useLines(parse)
        }
        loaded.onFailure { Timber.w(it, "Nine-key table %s could not be loaded", name) }
        return loaded.getOrNull() ?: NineKeyTable.EMPTY
    }

    /**
     * `customphrase` = 用户文件 + 内置 asset。
     *
     * 用户文件与内置表都用 2 字母门槛：内置表里 `xs`/`xk` 这类两字母系统短语（🤣/😂）
     * 是产品设定的一部分，4 字母门槛会把它们整批丢掉。
     */
    private fun loadPhrases(context: Context): NineKeyTable {
        val userRoot = context.getExternalFilesDir(null) ?: context.filesDir
        val userLines = runCatching {
            val file = java.io.File(userRoot, "data/pinyin/customphrase")
            if (file.isFile) file.bufferedReader().useLines { it.toList() } else emptyList()
        }.onFailure { Timber.w(it, "user customphrase could not be read") }
            .getOrDefault(emptyList())
        val assetLines = runCatching {
            context.assets.open("usr/share/fcitx5/pinyin/customphrase")
                .bufferedReader().useLines { it.toList() }
        }.onFailure { Timber.w(it, "built-in customphrase could not be read") }
            .getOrDefault(emptyList())
        val common = runCatching {
            context.assets.open(CommonPhrases.ASSET_PATH).bufferedReader().useLines {
                NineKeyCandidateRules.commonPairs(it).toList()
            }
        }.getOrDefault(emptyList())
        val pairs = sequence {
            yieldAll(NineKeyCandidateRules.phrasePairs(userLines.asSequence(), minAbbreviationLength = 2))
            yieldAll(NineKeyCandidateRules.phrasePairs(assetLines.asSequence(), minAbbreviationLength = 2))
            yieldAll(common)
        }
        return NineKeyTable.of(pairs).also {
            Timber.i(
                "customphrase loaded userLines=%d assetLines=%d phrases=%d",
                userLines.size, assetLines.size, it.size,
            )
        }
    }
}
