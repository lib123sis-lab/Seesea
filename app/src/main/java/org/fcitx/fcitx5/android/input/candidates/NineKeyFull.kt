/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.NineKeyPerf
import android.content.Context
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape
import timber.log.Timber

/**
 * Shared full-pinyin table (SLX1 compiled from t9-full and curated readings), used for partial or
 * incomplete pinyin runs. Keys are the T9 digits of every letter of the word's pinyin
 * (`可不可以 = 53285394`); the value keeps the pinyin syllables after `|` so the strip
 * can render a partial hint such as `5328539 -> ke bu ke y`.
 *
 * The keys are sorted, so a prefix query is a binary search plus a bounded forward walk.
 */
internal class NineKeyFull private constructor(
    private val keys: List<String>,
    private val offsets: IntArray,
    private val words: List<String>,
    private val pinyins: List<String>,
    private val dailyInitials: Map<String, List<String>> = emptyMap(),
    private val packed: PackedReadings? = null,
    private val weights: Map<String, Int> = emptyMap(),
    private val supplementalInitials: Map<String, Set<String>> = emptyMap(),
) {
    companion object {
        val EMPTY = NineKeyFull(emptyList(), intArrayOf(0), emptyList(), emptyList())

        private const val PREFIX_WALK_LIMIT = 512
        private const val RESIDENT_READING_BYTES = 1L shl 20

        /** 259: 一个短 String 的近似对象头/引用开销（字符数组另算）。 */
        private const val STRING_OVERHEAD = 40L

        fun load(context: Context): NineKeyFull = runCatching {
            val lexicon = SeeseaLexicon.load(context)
            val packed = context.assets.open("lexicon/full.slx").use { PackedReadings.read(it) }
            fromPacked(packed, lexicon)
        }.onFailure { Timber.w(it, "Nine-key full table could not be loaded") }
            .getOrElse { EMPTY }

        internal fun fromPacked(packed: PackedReadings, lexicon: SeeseaLexicon) =
            NineKeyFull(packed.keys, packed.offsets, packed.words, packed.readings,
                lexicon.daily, packed, lexicon.scores, lexicon.supplementalInitials)

        internal fun fromPacked(packed: PackedReadings, daily: Map<String, List<String>>, weights: Map<String, Int> = emptyMap()) =
            NineKeyFull(packed.keys, packed.offsets, packed.words, packed.readings, daily, packed, weights)

        fun parse(lines: Sequence<String>): NineKeyFull = parse(lines, emptySequence())

        fun parse(lines: Sequence<String>, daily: Sequence<String>): NineKeyFull {
            // The bundled table is sorted. Keep one range per code instead of two
            // Pair objects per word and a boxed offset for every bucket.
            val keys = ArrayList<String>()
            val words = ArrayList<String>()
            val pinyins = ArrayList<String>()
            var offsets = IntArray(64)
            var sorted = true
            val short = HashMap<String, MutableList<String>>()
            val additions = sortedMapOf<String, MutableSet<Pair<String, String>>>()
            for (row in daily) {
                val cols = row.split('\t', limit = 3)
                if (cols.size < 2) continue
                val word = cols[0]
                if (word.length < 2 || word.any { it !in '\u4e00'..'\u9fff' }) continue
                val reading = cols[1]
                val parts = reading.split('\'')
                if (parts.size != word.length || parts.any { s -> s.isEmpty() || s.any { it !in 'a'..'z' } }) continue
                val digits = NineKeyCandidateRules.encodeDigits(reading)
                if (digits.length > NineKeyCandidateRules.MAX_DIGITS) continue
                additions.getOrPut(digits) { linkedSetOf() }.add(word to reading)
                // Verified whole phrases only. No expansion of arbitrary long segmentation buckets.
                val key = NineKeyCandidateRules.encodeDigits(parts.joinToString("") { it.first().toString() })
                val bucket = short.getOrPut(key) { ArrayList() }
                if (word !in bucket) bucket += word
            }
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val digits = line.substring(0, eq).trim()
                if (digits.length < 2 || !digits.all { it in '2'..'9' }) return@forEach
                val extra = additions[digits]
                // 一行可以带多组 `word|pinyin`（同码词共享一个键）。旧实现只取第一组，
                // 等于把 `54543=礼节|li'jie|…|理解|li'jie|…` 里除 礼节 外的词全丢掉。
                var cursor = eq + 1
                while (cursor < line.length) {
                    val bar = line.indexOf('|', cursor)
                    if (bar <= cursor) break
                    val word = line.substring(cursor, bar).trim()
                    val next = line.indexOf('|', bar + 1)
                    val pinyin = line.substring(bar + 1, if (next < 0) line.length else next).trim()
                    cursor = if (next < 0) line.length else next + 1
                    if (word.isEmpty() || pinyin.isEmpty()) continue
                    if (keys.lastOrNull() != digits) {
                        if (keys.isNotEmpty() && digits < keys.last()) sorted = false
                        if (keys.size == offsets.size) offsets = offsets.copyOf(offsets.size * 2)
                        offsets[keys.size] = words.size
                        keys.add(digits)
                    }
                    extra?.remove(word to pinyin)
                    words.add(word)
                    pinyins.add(pinyin)
                }
            }
            if (words.isEmpty() && additions.isEmpty()) return EMPTY
            if (sorted && additions.isEmpty()) {
                return NineKeyFull(keys, offsets.copyOf(keys.size + 1).also {
                    it[keys.size] = words.size
                }, words, pinyins, short)
            }

            // Stable merge. Even an unsorted input with non-contiguous buckets
            // keeps all original rows before the daily additions of the same key.
            val order = if (sorted) null else keys.indices.sortedBy { keys[it] }
            val count = words.size + additions.values.sumOf { it.size }
            val mergedWords = Array(count) { "" }
            val mergedReadings = Array(count) { "" }
            val mergedKeys = ArrayList<String>(keys.size + additions.size)
            val mergedOffsets = IntArray(keys.size + additions.size + 1)
            var out = 0
            fun startBucket(key: String) {
                if (mergedKeys.lastOrNull() == key) return
                mergedOffsets[mergedKeys.size] = out
                mergedKeys.add(key)
            }
            val pending = additions.entries.iterator()
            var next = if (pending.hasNext()) pending.next() else null
            fun flushBefore(bound: String?) {
                while (true) {
                    val entry = next ?: break
                    if (bound != null && entry.key >= bound) break
                    for ((word, reading) in entry.value) {
                        startBucket(entry.key)
                        mergedWords[out] = word
                        mergedReadings[out++] = reading
                    }
                    next = if (pending.hasNext()) pending.next() else null
                }
            }
            for (pos in keys.indices) {
                val i = order?.get(pos) ?: pos
                flushBefore(keys[i])
                startBucket(keys[i])
                val end = if (i == keys.lastIndex) words.size else offsets[i + 1]
                for (j in offsets[i] until end) {
                    mergedWords[out] = words[j]
                    mergedReadings[out++] = pinyins[j]
                }
            }
            flushBefore(null)
            mergedOffsets[mergedKeys.size] = out
            return NineKeyFull(mergedKeys, mergedOffsets.copyOf(mergedKeys.size + 1),
                mergedWords.asList(), mergedReadings.asList(), short)
        }
    }

    fun weightOf(word: String) = weights[word] ?: 0

    fun dailyShortWords(digits: String): List<String> = dailyInitials[digits].orEmpty()

    fun canConfirmInitials(digits: String, word: String): Boolean =
        supplementalInitials[digits]?.contains(word) != true

    /** Keep a verified everyday phrase visible without displacing the leader or exact spellings.
     * Reorder only candidates which survived filtering. Pinned words are applied afterwards. */
    fun surfaceDailyChoice(digits: String, candidates: List<String>): List<String> {
        if (candidates.size < 4) return candidates
        val daily = dailyInitials[digits] ?: return candidates
        val index = candidates.indexOfFirst { it in daily }
        if (index < 3) return candidates
        val position = (2 until index).firstOrNull {
            NineKeyReadingShape.fullDigits(candidates[it], this) != digits
        } ?: return candidates
        return candidates.toMutableList().apply { add(position, removeAt(index)) }
    }

    val size: Int get() = keys.size

    /**
     * 256: 同一个 buffer 的深度前缀候选（展开窗 48/24 条）只算一次；容量 32 的 LRU 在
     * [NineKeyCandidateCache] 里有界，不会随会话增长。表不可变，所以按实例缓存安全。
     * 测试通过它断言命中率与容量。
     */
    internal val prefixCache = NineKeyCandidateCache()

    /**
     * 279：带读音的前缀补齐缓存。`localCandidates` 与展开窗会带上 `pinyinOut`，旧实现为避免
     * 读音列错位而完全绕过 [prefixCache]；这里缓存整对（词, 读音），命中时按同样的去重与
     * 截断规则重放，既不错位也不重复 walk。
     */
    internal val prefixPairCache = NineKeyPairCache()

    /**
     * 259: 粗略估算常驻堆（对象头 + 字符数组 + 引用数组）。full 表是九键最大的一块内存，
     * 报告里的"是否值得移出 APK/改用 mmap"以这个数为基准，而不是瞎猜。
     */
    fun approximateBytes(): Long {
        val reverseBytes = reverseIndex?.bytes ?: 0L
        packed?.let { return reverseBytes + it.storageBytes + dailyInitials.size * 144L }
        var bytes = 64L + reverseBytes
        for (key in keys) bytes += STRING_OVERHEAD + 2L * key.length
        for (word in words) bytes += STRING_OVERHEAD + 2L * word.length
        for (pinyin in pinyins) bytes += STRING_OVERHEAD + 2L * pinyin.length
        bytes += 4L * (keys.size + 1)
        bytes += 4L * words.size
        bytes += 4L * pinyins.size
        for ((key, bucket) in dailyInitials) bytes += 144L + 2L * key.length + 4L * bucket.size
        return bytes
    }

    /**
     * P2 只读诊断：桶数 / 总词数 / 最大桶长。与 [NineKeyTable.bucketStats] 同名同义，
     * 供 [NineKeyLexicon.diagnostics] 判断 full 表（6 MB 文本、常驻堆最大的一块）是否值得
     * 改成 mmap。不在按键路径上，也不改变加载/查询行为。
     */
    fun bucketStats(): NineKeyBucketStats {
        packed?.let { return NineKeyBucketStats(keys.size, words.size, it.maxBucket) }
        var maxBucket = 0
        for (i in keys.indices) {
            val length = offsets[i + 1] - offsets[i]
            if (length > maxBucket) maxBucket = length
        }
        return NineKeyBucketStats(keys.size, words.size, maxBucket)
    }

    // Immutable after warm-up. Store index + 1 so zero can mark an empty slot.
    // Linear probing compares the actual string and preserves the first pronunciation.
    private inner class ReadingIndex {
        // Keep load below 2/3 without rounding the array up to the next power of two.
        private val slots = ReadingSlots(words.size)
        val bytes get() = slots.bytes
        var size = 0
            private set

        private inline fun locate(hash: Int, matches: (Int) -> Boolean): Int {
            var at = ((hash xor (hash ushr 16)) and Int.MAX_VALUE) % slots.size
            while (true) {
                val row = slots[at]
                if (row == 0 || matches(row - 1)) break
                if (++at == slots.size) at = 0
            }
            return at
        }

        private fun slot(word: String) = locate(word.hashCode()) {
            packed?.sameWord(it, word) ?: (words[it] == word)
        }

        init {
            for (i in words.indices) {
                val at = if (packed == null) slot(words[i])
                else locate(packed.wordHash(i)) { packed.sameWord(it, i) }
                if (slots[at] == 0) {
                    slots[at] = i + 1
                    size++
                }
            }
        }

        operator fun get(word: String): String? {
            val index = slots[slot(word)] - 1
            return if (index < 0) null else pinyins[index]
        }
    }

    // Readers keep their own immutable index until the lookup completes. A trim
    // racing a build also invalidates its publication without blocking the UI.
    private val buildLock = Any()
    @Volatile private var reverseIndex: ReadingIndex? = null
    private val revision = java.util.concurrent.atomic.AtomicLong()
    private val pinyinByWord: ReadingIndex
        get() = reverseIndex ?: synchronized(buildLock) {
            reverseIndex ?: run {
                val version = revision.get()
                ReadingIndex().also { index ->
                    synchronized(revision) {
                        if (revision.get() == version) reverseIndex = index
                    }
                }
            }
        }

    internal fun releaseReverseIndex() = synchronized(revision) {
        // NineKeyLexicon builds the packed index off the key path before publishing its
        // snapshot. Dropping a compact one on trim would force a synchronous full-table
        // scan on the first reverse lookup. Keep at most 1 MiB with that snapshot only.
        // Never suppress cancellation of an in-flight build or keep an oversized table.
        if (packed != null && (reverseIndex?.bytes ?: Long.MAX_VALUE) <= RESIDENT_READING_BYTES)
            return@synchronized
        revision.incrementAndGet()
        reverseIndex = null
    }

    // Never rebuild the reverse index on a render or paging callback after memory trim.
    internal fun readyWordLookup(): ((String) -> Boolean)? =
        reverseIndex?.let { { word: String -> reverseIndex?.let { it[word] != null } ?: true } }

    fun pinyinOf(word: String): String? = pinyinByWord[word]

    /** Optional supplementary reads must not rebuild the reverse index after memory trim. */
    internal fun readyPinyinOf(word: String): String? = reverseIndex?.get(word)

    /**
     * 词条数（[words] 与 [pinyins] 一一对应）。只读访问器供离线索引构建使用，
     * 不改变表的加载/查询行为。
     */
    internal val wordCount: Int get() = words.size

    /** 第 [index] 个词；下标由调用方保证在 `0 until`[wordCount] 内。 */
    internal fun wordAt(index: Int): String = words[index]

    /**
     * Build [pinyinByWord] eagerly; the lexicon calls this on its loading thread so the first
     * mixed-run keystroke does not build the reverse index on the UI thread.
     */
    fun warmPinyinIndex(): Int = pinyinByWord.size

    private fun lowerBound(digits: String): Int {
        var low = 0
        var high = keys.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if ((packed?.compare(mid, digits) ?: keys[mid].compareTo(digits)) < 0) low = mid + 1 else high = mid
        }
        return low
    }

    fun hasKey(digits: String): Boolean {
        var i = lowerBound(digits)
        return i < keys.size && keys[i] == digits
    }

    /** Reuse the immutable index without treating digit collisions as homophones. */
    fun spelledWords(code: String, limit: Int = 6): List<String> =
        spelledWords(code, limit, null)

    /** Apply the digit, letter and boundary tests before charging a candidate slot. */
    internal fun spelledWords(code: String, limit: Int, requiredReading: String?): List<String> {
        if (limit <= 0 || code.length !in 3..40 || code.any { it !in 'a'..'z' }) return emptyList()
        val digits = NineKeyCandidateRules.encodeDigits(code)
        val bucket = lowerBound(digits)
        if (bucket >= keys.size || (packed?.compare(bucket, digits) ?: keys[bucket].compareTo(digits)) != 0)
            return emptyList()
        val results = ArrayList<String>()
        for (i in offsets[bucket] until offsets[bucket + 1]) {
            if (packed != null) {
                if (!packed.matchesSpelling(i, code)) continue
            } else if (pinyins[i].replace("'", "") != code) continue
            if (requiredReading != null && pinyins[i] != requiredReading) continue
            val word = words[i]
            if (word.length < 2 || word in results) continue
            results.add(word)
            if (results.size >= limit) break
        }
        return results
    }

    /** Every word and reading in a digit bucket, in the original order. */
    fun exactEntries(digits: String): List<Pair<String, String>> {
        val bucket = lowerBound(digits)
        if (bucket >= keys.size || keys[bucket] != digits) return emptyList()
        val start = offsets[bucket]
        return List(offsets[bucket + 1] - start) { index ->
            words[start + index] to pinyins[start + index]
        }
    }

    /** Append up to [max] words of an exact full-pinyin run; returns how many were added. */
    fun appendExact(
        digits: String,
        into: MutableList<String>,
        pinyinOut: MutableList<String>? = null,
        max: Int = 12
    ): Int {
        if (digits.isEmpty() || max <= 0) return 0
        val index = lowerBound(digits)
        if (index >= keys.size || keys[index] != digits) return 0
        var added = 0
        for (i in offsets[index] until offsets[index + 1]) {
            if (added >= max) break
            into.add(words[i])
            pinyinOut?.add(pinyins[i])
            added++
        }
        return added
    }

    /**
     * Append words whose full-pinyin key starts with [digits] (incomplete pinyin). Only runs of at
     * least four digits qualify, so a two-letter shorthand never pulls in arbitrary long words.
     * Shorter keys (closer completions) are preferred; at most [PREFIX_WALK_LIMIT] keys are read.
     */
    fun appendPrefix(
        digits: String,
        into: MutableList<String>,
        pinyinOut: MutableList<String>? = null,
        max: Int = 12
    ): Int {
        if (digits.length < 4 || max <= 0) return 0
        // 256: 不带读音的调用共享纯词缓存；279: 带读音的调用改走「词+读音」对缓存，
        // 两条路径互不混用（读音列必须与调用方列表一一对应）。
        val cacheKey = NineKeyCandidateCache.Key(digits, max)
        val pairKey = NineKeyPairCache.Key(digits, max)
        if (pinyinOut == null) {
            prefixCache.get(cacheKey)?.let { cached ->
                var added = 0
                for (word in cached) {
                    if (word in into) continue
                    into.add(word)
                    added++
                    if (added >= max) break
                }
                return added
            }
        } else {
            prefixPairCache.get(pairKey)?.let { cached ->
                var added = 0
                for ((word, pinyin) in cached) {
                    if (added >= max) break
                    if (word in into) continue
                    into.add(word)
                    pinyinOut.add(pinyin)
                    added++
                }
                return added
            }
        }
        NineKeyPerf.noteMainThreadScan("full.appendPrefix")
        val startedAt = System.nanoTime()
        val hits = ArrayList<Triple<Int, String, String>>()
        var i = lowerBound(digits)
        var scanned = 0
        while (i < keys.size && scanned < PREFIX_WALK_LIMIT) {
            if (packed?.let { it.compare(i, digits, prefix = true) != 0 } ?: !keys[i].startsWith(digits)) break
            val keyLength = packed?.keyLength(i) ?: keys[i].length
            scanned++
            if (keyLength >= digits.length) {
                val hitWord = words[offsets[i]]
                val hitPinyin = pinyins[offsets[i]]
                // 读音形状：`bushihenlijie`(2874443654543) 停在音节边界，`不是很理解啊`
                // 的键是 28744436545432——多出来的 `a` 是一个完整音节，不是「没打完」，
                // 这种补全会把「啊」顶到候选条第一格，直接跳过。
                if (NineKeyReadingShape.allowsPrefixReading(hitWord, digits, hitPinyin)) {
                    hits += Triple(keyLength, hitWord, hitPinyin)
                }
            }
            i++
        }
        NineKeyPerf.record(
            "full.prefixScan",
            (System.nanoTime() - startedAt) / 1_000_000L
        )
        if (hits.isEmpty()) {
            if (pinyinOut == null) prefixCache.put(cacheKey, emptyList())
            else prefixPairCache.put(pairKey, emptyList())
            return 0
        }
        hits.sortWith(compareBy<Triple<Int, String, String>> { it.first }
            .thenBy { it.second.length }
            .thenBy { it.second })
        // 256: rank once, then cache the ranked word list. The cache is never aware of the
        // caller's destination list, so a hit and a miss behave identically (dedupe against
        // `into`, cap at `max`).
        val ranked = ArrayList<Pair<String, String>>(minOf(max, hits.size))
        val seen = HashSet<String>()
        for ((_, word, pinyin) in hits) {
            if (!seen.add(word)) continue
            ranked.add(word to pinyin)
            if (ranked.size >= max) break
        }
        if (pinyinOut == null) prefixCache.put(cacheKey, ranked.map { it.first })
        else prefixPairCache.put(pairKey, ranked)
        var added = 0
        for ((word, pinyin) in ranked) {
            if (added >= max) break
            if (word in into) continue
            into.add(word)
            pinyinOut?.add(pinyin)
            added++
        }
        return added
    }

    /**
     * Cut [pinyin] (`ke'bu'ke'yi`) at the syllable boundary reached by [typedDigits]
     * (`5328539 -> ke bu ke y`). Used only for the left-column fallback hint.
     */
    fun partialHint(typedDigits: String, pinyin: String): String {
        if (typedDigits.isEmpty() || pinyin.isEmpty()) return ""
        val parts = ArrayList<String>(pinyin.count { it == '\'' } + 1)
        var consumed = 0
        for (syllable in pinyin.split('\'')) {
            if (syllable.isEmpty()) continue
            val syllableDigits = NineKeyCandidateRules.encodeDigits(syllable)
            if (consumed + syllableDigits.length <= typedDigits.length) {
                parts.add(syllable)
                consumed += syllableDigits.length
            } else {
                val remaining = typedDigits.length - consumed
                if (remaining > 0) {
                    val letters = StringBuilder()
                    var used = 0
                    for (ch in syllable) {
                        if (used >= remaining) break
                        letters.append(ch)
                        used++
                    }
                    if (letters.isNotEmpty()) parts.add(letters.toString())
                }
                break
            }
        }
        return parts.joinToString(" ")
    }
}
