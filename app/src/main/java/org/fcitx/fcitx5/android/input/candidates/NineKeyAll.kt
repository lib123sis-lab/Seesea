/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.data.lexicon.ninekey.G63DictProbe
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllKeys
import android.content.Context
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyBucketDecoder
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyPackFormats
import java.io.File
import java.io.InputStream
import timber.log.Timber

/** Reads a byte range of `t9-all.txt`; abstracted so unit tests can run without assets. */
internal interface NineKeyAllShardSource {
    fun lines(offset: Long, length: Int): List<String>
}

/** Reads a byte range of the binary container; one range is a standalone `.t9a` bucket. */
internal interface NineKeyAllBinaryShardSource {
    fun bytes(offset: Long, length: Int): ByteArray
}

/** Binary bucket ranges are complete `.t9a` containers laid out back-to-back in one asset. */
private class AssetBinaryShardSource(
    private val context: Context,
    private val asset: String,
) : NineKeyAllBinaryShardSource {
    override fun bytes(offset: Long, length: Int): ByteArray {
        val sample = G63DictProbe.current()
        val started = sample?.stamp()
        if (sample != null) sample.assetReads++
        try {
            context.assets.open(asset).use { input ->
                var skipped = 0L
                while (skipped < offset) {
                    val step = input.skip(offset - skipped)
                    if (step > 0) skipped += step
                    else if (input.read() >= 0) skipped++
                    else return ByteArray(0)
                }
                val buffer = ByteArray(length)
                var read = 0
                while (read < length) {
                    val step = input.read(buffer, read, length - read)
                    if (step < 0) break
                    read += step
                }
                return if (read == length) buffer else buffer.copyOf(read)
            }
        } finally { sample?.stop(G63DictProbe.READ, started) }
    }
}

/** Reads one `.t9a` bucket range from an installed external pack (`File`, not assets). */
private class FileBinaryShardSource(
    private val file: File,
) : NineKeyAllBinaryShardSource {
    override fun bytes(offset: Long, length: Int): ByteArray {
        val sample = G63DictProbe.current()
        val started = sample?.stamp()
        if (sample != null) sample.fileReads++
        try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val buffer = ByteArray(length)
                var read = 0
                while (read < length) {
                    val step = raf.read(buffer, read, length - read)
                    if (step < 0) break
                    read += step
                }
                return if (read == length) buffer else buffer.copyOf(read)
            }
        } finally { sample?.stop(G63DictProbe.READ, started) }
    }
}

private class AssetShardSource(
    private val context: Context,
    private val asset: String,
) : NineKeyAllShardSource {
    override fun lines(offset: Long, length: Int): List<String> {
        val sample = G63DictProbe.current()
        val started = sample?.stamp()
        if (sample != null) sample.textReads++
        try { context.assets.open(asset).use { input -> return readRange(input, offset, length) } }
        finally { sample?.stop(G63DictProbe.READ, started) }
    }

    private fun readRange(input: InputStream, offset: Long, length: Int): List<String> {
        var skipped = 0L
        while (skipped < offset) {
            val step = input.skip(offset - skipped)
            if (step > 0) {
                skipped += step
            } else if (input.read() >= 0) {
                skipped++
            } else {
                return emptyList()
            }
        }
        val buffer = ByteArray(length)
        var read = 0
        while (read < length) {
            val step = input.read(buffer, read, length - read)
            if (step < 0) break
            read += step
        }
        if (read <= 0) return emptyList()
        return String(buffer, 0, read, Charsets.UTF_8).lineSequence().toList()
    }
}

/**
 * Whole-dictionary nine-key fallback table (`t9-all.txt`, ~325k lines / 8 MiB).
 *
 * Every key is the T9 digit run of a word's full pinyin and the value is a word list
 * (`28926=不要|bu'yao`-style pinyin columns belong to [NineKeyFull]; this table has no
 * pinyin column). Words are at most four characters long and a key carries at most six
 * words, so the table is a compact index of everything the curated `t9-index`/`t9-full`
 * pair does not ship.
 *
 * It is only consulted as a last resort, after the index, full-pinyin and abbreviation
 * tables all failed to produce a candidate (`方案二：不预生成小表，查全量`). The full table
 * costs ~40 MiB of parsed strings, so [SHARDED_ALL] defaults to true: [load] reads only the
 * two-digit bucket a query requires, keeps the last [CACHE_BUCKETS] buckets in an LRU, and
 * falls back to the whole-table parse when the index is missing (or the switch is off).
 *
 * Keys are sorted, so a prefix query is a binary search ([lowerBound]) followed by a
 * bounded forward walk ([PREFIX_WALK_LIMIT] keys). Exact keys are included, and words
 * already present in the caller's destination list are not appended twice.
 */
internal class NineKeyAll private constructor(
    private val keys: NineKeyAllKeys,
    private val offsets: IntArray,
    private val words: Array<String>,
    private val sharded: Sharded? = null,
    private val fallbackLoader: (() -> NineKeyAll)? = null,
    /**
     * 任务 C：`t9-all.txt` 已从 assets 移除后，t9a 桶损坏时的降级表（内置 SLX1）。
     * 非 null 时本对象不查自己的 keys/words，而是把 [hasKey]/[appendPrefix] 直接转发给它，
     * 因为 `t9-full` 恰好覆盖了「精确码 + 前缀」两条九键路径。
     */
    private val fullOnly: NineKeyFull? = null,
    /**
     * 外置九键包（任务三.5）与内置词表**叠加**：外置包作主表（curated 优先），内置表挂在
     * [layers] 里作并集补充，查询时主表结果在前、逐层补齐、按词去重。
     *
     * 为什么不在加载期合并成一张表：两张 `.t9a` 各约 25 MB、解析后常驻以十 MB 计，
     * 启动时合并等于把两份词表同时读进内存并重排；分层查询只让每条命中的桶各解码一次，
     * 内存上限仍是单份预算（union 时两份各分一半，见 [load]）。
     */
    private val layers: List<NineKeyAll> = emptyList(),
    private val wordPool: NineKeyBucketDecoder.WordPool? = null,
) {
    /** Lazily parsed whole text table, used only when a shard fails to decode. */
    @Volatile
    private var fallbackTable: NineKeyAll? = null

    private fun fallbackTable(): NineKeyAll? =
        fallbackTable ?: fallbackLoader?.invoke()?.also { fallbackTable = it }
    companion object {
        val EMPTY = NineKeyAll(NineKeyAllKeys.EMPTY, intArrayOf(0), emptyArray())

        /**
         * Upper bound on the number of keys visited by one [appendPrefix] call. A key holds at
         * most six words, so one query reads at most 512 keys / 3 072 word strings.
         */
        internal const val PREFIX_WALK_LIMIT = 512

        /** 259: 一个短 String 的近似对象头/引用开销（字符数组另算）。 */
        private const val STRING_OVERHEAD = 40L

        private const val ALL_ASSET = "usr/share/fcitx5/pinyin/t9-all.txt"
        private const val ALL_BINARY_ASSET = "usr/share/fcitx5/pinyin/t9-all.t9a"
        private const val INDEX_ASSET = "usr/share/fcitx5/pinyin/t9-all.idx"

        /** 清单 8：按需分片的默认值；运行时可被 [setShardedEnabled] 覆盖（prefs 开关）。 */
        const val SHARDED_ALL = true

        /**
         * 外置包与内置表叠加时的预算分母：两张分片表各拿一半桶数/字节上限，
         * 使 union 的常驻上限仍等于单表的 [NORMAL_RESIDENT_BYTES]。
         */
        internal const val UNION_SHARE = 2

        @Volatile
        private var shardedEnabled = SHARDED_ALL

        /** 清单 8：prefs 开关。false 时回退到旧的全量解析（常驻 ~40 MiB）。 */
        fun setShardedEnabled(enabled: Boolean) {
            shardedEnabled = enabled
        }

        /** 同时驻留的桶数量上限；实际还会受 [NORMAL_RESIDENT_BYTES] 约束。 */
        const val NORMAL_CACHE_BUCKETS = 5

        /** 低内存设备只常驻两个桶，给 32 候选/10 字词条留出堆空间（F2）。 */
        const val LOW_RAM_CACHE_BUCKETS = 2

        /**
         * 常驻上限（F2，2026-11-24 重算）：t9 全量升到 813k 词后，最大桶（94）实测解压后
         * 约 15.28 MiB，旧的 8 MiB 预算会退化成「只留一个桶」。普通机 20 MiB 可容纳最大桶
         * 加一个中等桶；低内存机取 16 MiB，刚好放下最大桶（6 MiB 连一桶都放不下，反而每次
         * 2 字母前缀都重解码）。峰值风险：lowRam 两桶最坏约 30 MiB，见报告。
         */
        const val NORMAL_RESIDENT_BYTES = 20L * 1024 * 1024

        const val LOW_RAM_RESIDENT_BYTES = 16L * 1024 * 1024

        /** Compatibility aliases: old callers/tests used a single baseline budget. */
        const val CACHE_BUCKETS = NORMAL_CACHE_BUCKETS

        const val MAX_RESIDENT_BYTES = NORMAL_RESIDENT_BYTES

        /** 按设备档位选择 (桶数, 字节预算)；JVM 测试直接调用，避免伪造 ActivityManager。 */
        internal fun shardBudget(lowRamDevice: Boolean): Long =
            if (lowRamDevice) LOW_RAM_RESIDENT_BYTES else NORMAL_RESIDENT_BYTES

        internal fun shardCapacity(lowRamDevice: Boolean): Int =
            if (lowRamDevice) LOW_RAM_CACHE_BUCKETS else NORMAL_CACHE_BUCKETS

        private fun loadBudget(): Pair<Int, Long> {
            val lowRam = NineKeyPerf.isLowMemoryDevice
            return shardCapacity(lowRam) to shardBudget(lowRam)
        }

        fun load(context: Context): NineKeyAll = load(context, null, null)

        /**
         * Load the whole-dictionary table from an optional external nine-key pack.
         *
         * @param externalDir unpacked, receipt-validated `ninekey-pack/v1` directory, or null to
         * use the builtin assets only
         * @param fullFallback table used when a `.t9a` bucket fails to decode (task C: the text
         * `t9-all.txt` asset no longer ships, so without this the table would go silently empty)
         *
         * Priority: external pack shards → builtin binary shards → builtin text shards (the
         * `t9-all.txt` asset was removed, so this level normally fails) → [fullFallback] →
         * full text parse. Every level is wrapped, so a broken pack or index only costs a log
         * line and the next level takes over; this method never throws.
         *
         * When an external pack loads it is **not** a replacement: the builtin table is attached
         * as a [layers] fallback so a word that only exists in either table is still reachable
         * (union, curated pack first). Each of the two shard tables then gets half the usual
         * bucket/byte budget, so the union does not double the resident memory ceiling.
         */
        fun load(context: Context, externalDir: File?, fullFallback: NineKeyFull?): NineKeyAll {
            val degrade: () -> NineKeyAll = {
                fullFallback?.let { NineKeyAll.fromFull(it) } ?: loadFull(context)
            }
            val external = externalDir?.let { dir ->
                runCatching { loadBinarySharded(dir, degrade, share = UNION_SHARE) }
                    .onFailure {
                        Timber.w(
                            it,
                            "External nine-key pack %s is unreadable, falling back to builtin assets",
                            dir.name
                        )
                    }
                    .getOrNull()
            }
            if (external != null) {
                // 并集：外置包为主表，内置表在层里补齐。内置表读失败时外置包仍可用。
                val builtin = runCatching {
                    loadBinarySharded(context, degrade, share = UNION_SHARE)
                }.onFailure {
                    Timber.w(it, "Builtin nine-key table unavailable next to the external pack")
                }.getOrNull()
                return if (builtin != null) external.withLayers(listOf(builtin)) else external
            }
            if (!shardedEnabled) {
                return runCatching { loadBinaryFull(context) }
                    .onFailure { Timber.w(it, "Nine-key binary table unavailable") }
                    .getOrNull()
                    ?: degrade()
            }
            return runCatching { loadBinarySharded(context, degrade) }
                .onFailure { Timber.w(it, "Nine-key binary shards unavailable") }
                .getOrNull()
                ?: runCatching { loadSharded(context, degrade) }
                    .onFailure { Timber.w(it, "Nine-key text shards unavailable, falling back to full parse") }
                    .getOrNull()
                ?: degrade()
        }

        private fun loadFull(context: Context): NineKeyAll = runCatching {
            context.assets.open(ALL_ASSET)
                .bufferedReader().useLines { lines -> parse(lines) }
        }.onFailure { Timber.w(it, "Nine-key all table could not be loaded") }
            .getOrElse { EMPTY }

        private fun loadSharded(context: Context, degrade: () -> NineKeyAll): NineKeyAll {
            val index = context.assets.open(INDEX_ASSET)
                .bufferedReader().useLines { lines -> NineKeyAllIndex.parse(lines) }
                ?: error("t9-all.idx has no buckets")
            require(!index.binary) { "t9-all.idx is a binary index" }
            val (capacity, budget) = loadBudget()
            val sharded = Sharded(
                index = index,
                source = AssetShardSource(context, ALL_ASSET),
                capacity = capacity,
                maxResidentBytes = budget,
            )
            return NineKeyAll(NineKeyAllKeys.EMPTY, intArrayOf(0), emptyArray(), sharded, degrade)
        }

        /**
         * Binary shards: `t9-all.idx` v2 lists one byte range per two-digit bucket, and every
         * range is a complete `.t9a` container. A probe parse of the first bucket rejects a
         * stale/hand-edited index before the keyboard starts using it.
         */
        private fun loadBinarySharded(
            context: Context,
            degrade: () -> NineKeyAll,
            share: Int = 1,
        ): NineKeyAll {
            val index = context.assets.open(INDEX_ASSET)
                .bufferedReader().useLines { lines -> NineKeyAllIndex.parse(lines) }
                ?: error("t9-all.idx has no buckets")
            return buildBinarySharded(
                index = index,
                source = AssetBinaryShardSource(context, ALL_BINARY_ASSET),
                degrade = degrade,
                share = share,
            )
        }

        /**
         * External pack variant: `t9-all.idx` and `t9-all.t9a` live next to `manifest.json`.
         * The container name comes from the index but must be the whitelisted file name — a
         * crafted `file=../../..` can never escape the pack directory.
         */
        private fun loadBinarySharded(
            packDir: File,
            degrade: () -> NineKeyAll,
            share: Int = 1,
        ): NineKeyAll {
            // The pack zip is flat (`manifest.json` + the two tables), unlike the nested asset
            // path used for the builtin copy.
            val index = File(packDir, NineKeyPackFormats.IDX_FILE)
                .bufferedReader(Charsets.UTF_8).useLines { lines -> NineKeyAllIndex.parse(lines) }
                ?: error("external t9-all.idx has no buckets")
            val container = index.container ?: error("external t9-all.idx has no container")
            require(container == NineKeyPackFormats.T9A_FILE) {
                "external t9-all.idx points at unexpected container '$container'"
            }
            return buildBinarySharded(
                index = index,
                source = FileBinaryShardSource(File(packDir, container)),
                degrade = degrade,
                share = share,
            )
        }

        private fun buildBinarySharded(
            index: NineKeyAllIndex,
            source: NineKeyAllBinaryShardSource,
            degrade: () -> NineKeyAll,
            share: Int = 1,
        ): NineKeyAll {
            require(index.binary) { "t9-all.idx is not a binary index" }
            val probe = index.firstBucket() ?: error("t9-all.idx has no buckets")
            NineKeyAllBinary.parse(source.bytes(probe.offset, probe.length))
                ?: error("first binary bucket does not decode")
            val (capacity, budget) = loadBudget()
            val divisor = if (share >= 1) share else 1
            val sharded = Sharded(
                index = index,
                source = source,
                capacity = maxOf(1, capacity / divisor),
                maxResidentBytes = maxOf(1L, budget / divisor),
            )
            return NineKeyAll(NineKeyAllKeys.EMPTY, intArrayOf(0), emptyArray(), sharded, degrade)
        }

        private fun loadBinaryFull(context: Context): NineKeyAll? =
            context.assets.open(ALL_BINARY_ASSET).use { NineKeyAllBinary.parse(it) }

        /** Visible for tests: inject an in-memory shard source instead of Android assets. */
        internal fun forShards(
            index: NineKeyAllIndex,
            source: NineKeyAllShardSource,
            capacity: Int = NORMAL_CACHE_BUCKETS,
            maxResidentBytes: Long = NORMAL_RESIDENT_BYTES,
        ): NineKeyAll = NineKeyAll(
            NineKeyAllKeys.EMPTY,
            intArrayOf(0),
            emptyArray(),
            Sharded(index, source, capacity, maxResidentBytes),
        )

        /** Visible for tests: binary containers concatenated behind one v2 index. */
        internal fun forBinaryShards(
            index: NineKeyAllIndex,
            source: NineKeyAllBinaryShardSource,
            capacity: Int = NORMAL_CACHE_BUCKETS,
            maxResidentBytes: Long = NORMAL_RESIDENT_BYTES,
            fallback: (() -> NineKeyAll)? = null,
        ): NineKeyAll = NineKeyAll(
            NineKeyAllKeys.EMPTY,
            intArrayOf(0),
            emptyArray(),
            Sharded(index, source, capacity, maxResidentBytes),
            fallback,
        )

        /**
         * Parse `digits=word1|word2|...` lines. Blank lines and `#` comments are skipped, the
         * code must consist of 2–9 digits and be at least two digits long (a single digit key
         * would fan out into the whole dictionary). Empty words are dropped; a word repeated
         * within the same key is kept once.
         */
        /** Adapter used by [NineKeyAllBinary]: the constructor stays private to this file. */
        internal fun fromDecoded(
            keys: NineKeyAllKeys.Compact,
            offsets: IntArray,
            wordPool: NineKeyBucketDecoder.WordPool,
        ): NineKeyAll = NineKeyAll(keys, offsets, emptyArray(), wordPool = wordPool)

        /**
         * 任务 C：t9a 桶损坏时的降级表。把 [NineKeyFull]（内置 SLX1）包装成
         * [NineKeyAll]，使 `Sharded.degraded` 之后的 [hasKey]/[appendPrefix] 仍然有数据可用，
         * 而不是返回空表。
         */
        internal fun fromFull(full: NineKeyFull): NineKeyAll =
            NineKeyAll(NineKeyAllKeys.EMPTY, intArrayOf(0), emptyArray(), fullOnly = full)

        /**
         * A word cell must be a bare word face. `t9-full.txt`-style rows pack `code=word` cells
         * into one line; only the face is a candidate, never the `934945=` prefix.
         */
        private fun wordFace(chunk: String): String {
            val trimmed = chunk.trim()
            if ('=' !in trimmed) return trimmed
            return trimmed.substringAfterLast('=').trim()
        }

        fun parse(lines: Sequence<String>): NineKeyAll {
            val entries = ArrayList<Pair<String, String>>()
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val digits = line.substring(0, eq).trim()
                if (digits.length < 2 || !digits.all { it in '2'..'9' }) return@forEach
                val value = line.substring(eq + 1)
                if (value.isBlank()) return@forEach
                val seen = HashSet<String>()
                for (chunk in value.split('|')) {
                    val word = wordFace(chunk)
                    if (word.isEmpty() || !seen.add(word)) continue
                    entries += digits to word
                }
            }
            if (entries.isEmpty()) return EMPTY
            entries.sortBy { it.first }
            val keys = ArrayList<String>(entries.size)
            val offsets = ArrayList<Int>(entries.size + 1)
            val words = ArrayList<String>(entries.size)
            for ((digits, word) in entries) {
                if (keys.isNotEmpty() && keys.last() == digits) {
                    words.add(word)
                } else {
                    keys.add(digits)
                    offsets.add(words.size)
                    words.add(word)
                }
            }
            offsets.add(words.size)
            return NineKeyAll(NineKeyAllKeys.Text(keys.toTypedArray()), offsets.toIntArray(), words.toTypedArray())
        }
    }

    private class Sharded(
        val index: NineKeyAllIndex,
        private val capacity: Int,
        private val maxResidentBytes: Long,
        private val loader: (NineKeyAllIndex.Bucket) -> NineKeyAll?,
    ) {
        /** A bucket failed to decode; callers must fall back to the whole text table. */
        @Volatile
        var degraded: Boolean = false
            private set

        constructor(index: NineKeyAllIndex, source: NineKeyAllShardSource, capacity: Int,
                    maxResidentBytes: Long) :
            this(index, capacity, maxResidentBytes, { range ->
                NineKeyAll.parse(source.lines(range.offset, range.length).asSequence())
            })

        constructor(index: NineKeyAllIndex, source: NineKeyAllBinaryShardSource, capacity: Int,
                    maxResidentBytes: Long) :
            this(index, capacity, maxResidentBytes, { range ->
                NineKeyAllBinary.parse(source.bytes(range.offset, range.length))
            })

        private data class Entry(val table: NineKeyAll, val bytes: Long)
        private val lock = Any()
        private val cache = LinkedHashMap<String, Entry>(capacity, 0.75f, true)

        private var residentBytes = 0L
        private var epoch = 0L

        fun cached(bucket: String): NineKeyAll? =
            if (index.bucketOf(bucket) == null) EMPTY else synchronized(lock) { cache[bucket]?.table }

        fun tableFor(bucket: String): NineKeyAll? {
            val sample = G63DictProbe.current()
            val cacheWait = sample?.stamp()
            val loadingEpoch = synchronized(lock) {
                sample?.stop(G63DictProbe.LOCK, cacheWait)
                cache[bucket]?.let { if (sample != null) sample.hit++; return it.table }
                epoch
            }
            val range = index.bucketOf(bucket) ?: run { if (sample != null) sample.absent++; return null }
            if (sample != null) sample.miss++
            val parsed = runCatching { loader(range) }
                .onFailure { Timber.w(it, "Nine-key bucket %s could not be decoded", bucket) }
                .getOrNull()
                ?: run {
                    degraded = true
                    NineKeyAll.EMPTY
                }
            val estimateStart = sample?.stamp()
            val bytes = parsed.approximateBytes()
            sample?.stop(G63DictProbe.ESTIMATE, estimateStart)
            val insertWait = sample?.stamp()
            return synchronized(lock) {
                sample?.stop(G63DictProbe.LOCK, insertWait)
                // A trim invalidates this load, but its current caller can still use the result.
                if (loadingEpoch != epoch) return@synchronized parsed
                // Another caller may have completed this bucket while we decoded outside the lock.
                cache[bucket]?.let { return@synchronized it.table }
                cache[bucket] = Entry(parsed, bytes)
                residentBytes += bytes
                // LRU 驱逐：先按桶数上限，再按常驻字节预算（至少保留一个桶）。
                while ((cache.size > capacity || residentBytes > maxResidentBytes) && cache.size > 1) {
                    val eldest = cache.entries.iterator().next()
                    residentBytes -= eldest.value.bytes
                    cache.remove(eldest.key)
                }
                parsed
            }
        }

        /** TRIM_MEMORY: decoded buckets rebuild from the asset on the next query. */
        fun clearCache() {
            synchronized(lock) {
                cache.clear()
                residentBytes = 0L
                epoch++
            }
        }

        fun approximateBytes(): Long = synchronized(lock) { index.approximateBytes() + residentBytes }

        fun residentBuckets(): List<String> = synchronized(lock) { cache.keys.toList() }
    }

    val size: Int get() = sharded?.index?.totalKeys ?: keys.size

    /**
     * 259: 粗略估算常驻堆（对象头 + 字符数组 + 引用数组），与 [NineKeyFull.approximateBytes]
     * 同名同义，供报告比较第三分片的内存代价（无 pinyin 列，约少三分之一）。分片模式下只
     * 统计已驻留的桶，因此数量随 [CACHE_BUCKETS] 波动。
     */
    fun approximateBytes(): Long {
        val layersBytes = layers.sumOf { it.approximateBytes() }
        sharded?.let { return it.approximateBytes() + layersBytes }
        var bytes = 64L + (wordPool?.approximateBytes() ?: 0L)
        bytes += keys.budgetBytes()
        for (word in words) bytes += STRING_OVERHEAD + 2L * word.length
        bytes += 4L * (keys.size + 1)
        bytes += 4L * words.size
        return bytes + layersBytes
    }

    private fun lowerBound(digits: String): Int {
        var low = 0
        var high = keys.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (keys.compareAt(mid, digits) < 0) low = mid + 1 else high = mid
        }
        return low
    }

    fun hasKey(digits: String): Boolean {
        if (digits.length < 2) return false
        val shard = sharded
        val own = when {
            fullOnly != null -> fullOnly.hasKey(digits)

            shard != null -> {
                val table = shard.tableFor(digits.take(2))
                if (shard.degraded) fallbackTable()?.hasKey(digits) == true
                else table?.hasKey(digits) == true
            }

            else -> {
                val i = lowerBound(digits)
                i < keys.size && keys.compareAt(i, digits) == 0
            }
        }
        if (own) return true
        // Union layers (external pack + builtin table): a key carried by either table counts.
        return layers.any { it.hasKey(digits) }
    }

    /** Pin resident shards for one UI lookup. A concurrent trim cannot turn this read into disk I/O. */
    internal fun residentPrefix(bucket: String): NineKeyAll? {
        if (bucket.length < 2) return EMPTY
        val shard = sharded
        if (shard == null && layers.isEmpty()) return this
        val own = when {
            shard == null -> NineKeyAll(keys, offsets, words, fullOnly = fullOnly, wordPool = wordPool)
            shard.degraded -> fallbackTable ?: if (fallbackLoader == null) EMPTY else return null
            else -> shard.cached(bucket) ?: return null
        }
        if (layers.isEmpty()) return own
        val extra = layers.map { it.residentPrefix(bucket) ?: return null }.filterNot { it === EMPTY }
        return if (extra.isEmpty()) own else own.withLayers(extra)
    }

    internal fun warmPrefix(bucket: String) {
        sharded?.let {
            if (!it.degraded) it.tableFor(bucket)
            if (it.degraded) fallbackTable()
        }
        layers.forEach { it.warmPrefix(bucket) }
    }

    /** Attach extra tables searched after this one (curated pack wins). */
    internal fun withLayers(extra: List<NineKeyAll>): NineKeyAll {
        require(extra.none { it === this }) { "a nine-key table cannot layer itself" }
        return NineKeyAll(keys, offsets, words, sharded, fallbackLoader, fullOnly, layers + extra, wordPool)
    }

    /** Visible for tests: tables merged after this one. */
    internal fun layerCount(): Int = layers.size

    /** Visible for tests: buckets currently held by the LRU (empty in full-table mode). */
    internal fun residentBuckets(): List<String> {
        val own = sharded?.residentBuckets().orEmpty()
        if (layers.isEmpty()) return own
        return own + layers.flatMap { it.residentBuckets() }
    }

    /**
     * F2: drop decoded shard buckets and the lazily parsed whole table when the system presses
     * memory. Both rebuild from assets on the next query, so trimming is invisible to input;
     * keeping the 20 MiB budget alive while the IME is hidden is what we want to avoid.
     */
    fun trimMemory() {
        sharded?.clearCache()
        fallbackTable = null
        layers.forEach { it.trimMemory() }
    }

    /**
     * Append up to [max] words whose full-pinyin key starts with [digits].
     *
     * Complexity: `O(log K)` for the binary search plus a bounded walk over at most
     * [PREFIX_WALK_LIMIT] keys (≤ 3 072 word strings), then an in-memory sort of the hits.
     * Matching keys are ranked by completion length first (shorter key = closer completion),
     * then by word length and word, so the result is deterministic.
     *
     * Returns how many words were added. Before the third shard has loaded the caller holds
     * [EMPTY] and this method returns 0.
     */
    fun appendPrefix(digits: String, into: MutableList<String>, max: Int = 12): Int {
        if (digits.length < 2 || max <= 0) return 0
        fullOnly?.let { return it.appendPrefix(digits, into, max = max) }
        val added = appendPrefixOwn(digits, into, max)
        if (layers.isEmpty() || added >= max) return added
        // Union layers: curated/external results keep their place, the builtin table only fills
        // the remaining slots and never duplicates a word the primary table already returned.
        var total = added
        for (layer in layers) {
            if (total >= max) break
            val probe = ArrayList<String>(max - total)
            layer.appendPrefix(digits, probe, max - total)
            for (word in probe) {
                if (total >= max) break
                if (word in into) continue
                into.add(word)
                total++
            }
        }
        return total
    }

    /** Own-table prefix scan (no union layers). */
    private fun appendPrefixOwn(digits: String, into: MutableList<String>, max: Int): Int {
        sharded?.let { shard ->
            val table = shard.tableFor(digits.take(2))
            if (shard.degraded) {
                G63DictProbe.current()?.let { it.degraded++ }
                return fallbackTable()?.appendPrefix(digits, into, max) ?: 0
            }
            return table?.appendPrefix(digits, into, max) ?: 0
        }
        val sample = G63DictProbe.current()
        val scanStart = sample?.stamp()
        val hits = ArrayList<Triple<Int, Int, String>>()
        var i = lowerBound(digits)
        var scanned = 0
        while (i < keys.size && scanned < PREFIX_WALK_LIMIT) {
            if (!keys.startsWith(i, digits)) break
            scanned++
            // 341: the exact-length key must be included. Typing a full 12-digit phrase code
            // (`989426448586 -> 豫章故郡`) used to return 0 hits here, so the long phrase was
            // unreachable even though the shard contains it.
            val keyLength = keys.lengthAt(i)
            for (j in offsets[i] until offsets[i + 1]) {
                val word = wordPool?.get(j) ?: words[j]
                hits += Triple(keyLength, word.length, word)
            }
            i++
        }
        sample?.stop(G63DictProbe.SCAN, scanStart)
        if (sample != null) { sample.scanned += scanned; sample.hits += hits.size }
        if (hits.isEmpty()) return 0
        val sortStart = sample?.stamp()
        hits.sortWith(
            compareBy<Triple<Int, Int, String>> { it.first }
                .thenBy { it.second }
                .thenBy { it.third }
        )
        sample?.stop(G63DictProbe.SORT, sortStart)
        val selectStart = sample?.stamp()
        val seen = HashSet<String>()
        var added = 0
        for ((_, _, word) in hits) {
            if (added >= max) break
            if (!seen.add(word)) continue
            if (word in into) continue
            into.add(word)
            added++
        }
        sample?.stop(G63DictProbe.SELECT, selectStart)
        return added
    }
}
