/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.NineKeyPerf

/**
 * Read-only view of one shipped `digits -> words` table (E4).
 *
 * The map representation costs one `String` key object per run, a `List` per run and a hash
 * lookup per query; on the typing path this class instead keeps three flat arrays — sorted keys,
 * the word offset of every key, and the words themselves — so a query is a binary search plus a
 * walk over a slice, without building a temporary list. For the large shipped index, [compactIndex] keeps only
 * byte offsets and decodes the requested words on demand.
 *
 * E7.1 adds a fourth array, [byLength]: for every key length, the indices of the keys of exactly
 * that length, in ascending key order. Prefix queries ([appendPrefixWords]) need their hits ranked
 * by *decreasing* key length, and a one-digit prefix owns 25,964 keys in the shipped table, so the
 * old "walk the whole prefix run, then sort" cost a full run scan per keystroke. With the index the
 * walk can start at the longest length and stop as soon as `max` prefixes are collected.
 */
internal class NineKeyTable private constructor(
    private val keys: List<String>,
    private val offsets: IntArray,
    private val wordData: List<String>,
    /**
     * E7.1: `byLength[len]` = indices into [keys] whose key is exactly `len` digits long, ascending
     * by key (it is filled in index order). A prefix class is an interval of the fully sorted key
     * array; intersected with a fixed-length sub-sequence it stays one contiguous interval, so a
     * prefix lookup only has to binary-search each length group instead of scanning the whole run.
     */
    internal val byLength: Array<IntArray>
) {
    /**
     * 256: 同一 buffer 的简拼前缀候选只扫一次。表加载后不可变，所以按实例持有 LRU 不会读到
     * 过期结果；测试通过它断言命中率与容量上限。
     */
    internal val prefixCache = NineKeyCandidateCache()

    /**
     * 279：精确数字串的桶缓存（`code -> words`）。
     *
     * 一次发布里同一串会被问多次：本串、每个切分点的左右两段、左列每一行的代码。
     * 之前每次都是一次 20 万键的二分 + 切片复制；表加载后不可变，所以按实例缓存 32 个
     * (digits, max) 槽是安全的，命中时按与未命中完全相同的顺序/截断规则重放。
     */
    internal val wordCache = NineKeyCandidateCache()

    /**
     * E7.1 诊断计数：[appendPrefixWords] 未命中缓存时真正调用 [String.startsWith] 的次数。
     *
     * 单键前缀以前一次要扫 25,964 个 key（旧实现），现在按 key 长度倒序遍历、每组二分一次，
     * 次数只与命中的长度组数和收集到的候选条数有关。只给单测断言「不再扫整段 run」用，
     * 生产逻辑不读它；用 [java.util.concurrent.atomic.AtomicInteger] 是因为展开窗可能在
     * 后台线程查询同一张表。
     */
    internal val startsWithCalls = java.util.concurrent.atomic.AtomicInteger()

    /** The two lists share one immutable UTF-8 payload. No mutable decoder position is shared. */
    private class PackedStrings(
        val bytes: ByteArray,
        val starts: IntArray,
        override val size: Int
    ) : AbstractList<String>() {
        override fun get(index: Int) = String(bytes, starts[index] ushr 8, starts[index] and 255, Charsets.UTF_8)

        fun compare(index: Int, digits: String, prefix: Boolean): Int {
            val offset = starts[index] ushr 8
            val length = starts[index] and 255
            for (i in 0 until minOf(length, digits.length)) {
                val diff = bytes[offset + i].toInt() - digits[i].code
                if (diff != 0) return diff
            }
            return if (prefix && length >= digits.length) 0 else length - digits.length
        }
    }

    private fun compareKey(index: Int, digits: String): Int =
        if (keys is PackedStrings) keys.compare(index, digits, false) else keys[index].compareTo(digits)

    private fun matchesPrefix(index: Int, digits: String): Boolean =
        if (keys is PackedStrings) keys.compare(index, digits, true) == 0 else keys[index].startsWith(digits)

    companion object {
        /** 259: 一个短 String 的近似对象头/引用开销（字符数组另算）。 */
        private const val STRING_OVERHEAD = 40L

        /**
         * 279：低于这个 `max` 的取桶不缓存。候选条永远是 8/32/64 条；分段 DP 的 3/4 条
         * 跨度多而重复少，建缓存反而多一次分配。
         */
        private const val MIN_CACHED_MAX = 8

        /** E7.1: 空长度组共享同一个零长数组，避免为 96 个空槽各建一个对象。 */
        private val EMPTY_INDICES = IntArray(0)

        /** Table without any entry; a missing or corrupted asset degrades to this. */
        val EMPTY =
            NineKeyTable(emptyList(), intArrayOf(0), emptyList(), lengthBuckets(emptyArray()))

        /**
         * E7.1: 建 [byLength]。两遍扫描：先数每个长度各有多少 key，再按下标升序回填 —— 于是
         * 每个长度组天然是 keys 升序，前缀查询可以直接二分。空槽共享 [EMPTY_INDICES]。
         *
         * 成本：对 [keys] 两次线性扫描 + 写 `keys.size` 个 int，与 [of] 里已有的
         * `sortWith` / 桶内去重相比是常数级开销（201,273 桶上实测见单测）。
         * 长度上界由 [of] 的 `MIN_DIGITS..MAX_DIGITS` 过滤保证，所以下标不会越界。
         */
        internal fun lengthBuckets(keys: Array<String>): Array<IntArray> {
            val slots = NineKeyCandidateRules.MAX_DIGITS + 1
            val counts = IntArray(slots)
            for (key in keys) counts[key.length]++
            val filled = IntArray(slots)
            val groups = Array(slots) { length ->
                if (counts[length] == 0) EMPTY_INDICES else IntArray(counts[length])
            }
            for (index in keys.indices) {
                val length = keys[index].length
                groups[length][filled[length]++] = index
            }
            return groups
        }

        /**
         * Compile the sorted, deduplicated v2 asset directly into primitive offset arrays.
         * Ownership of [bytes] is transferred to the table. Noncanonical data falls back to the
         * general parser in NineKeyLexicon. The shipped asset is parity-tested bucket by bucket.
         */
        fun compactIndex(bytes: ByteArray): NineKeyTable? {
            val header = "#t9-index v2\n".toByteArray()
            // One 24-bit byte offset and one 8-bit byte length per slice.
            // Larger external tables keep the general parser; never truncate.
            if (bytes.size > 0x1000000 || bytes.size < header.size || !header.indices.all { bytes[it] == header[it] }) return null
            var runs = 0
            var words = 0
            for (b in bytes) {
                when (b.toInt()) {
                    '='.code -> { runs++; words++ }
                    '|'.code -> words++
                }
            }
            val keyStarts = IntArray(runs)
            val wordStarts = IntArray(words)
            val offsets = IntArray(runs + 1)
            var key = 0
            var word = 0
            var pos = header.size
            while (pos < bytes.size) {
                val start = pos
                while (pos < bytes.size && bytes[pos].toInt() in '2'.code..'9'.code) pos++
                val length = pos - start
                if (length == 0 || pos >= bytes.size || bytes[pos++].toInt() != '='.code) return null
                if (length !in NineKeyCandidateRules.MIN_DIGITS..NineKeyCandidateRules.MAX_DIGITS) {
                    while (pos < bytes.size && bytes[pos++].toInt() != 10) Unit
                    continue
                }
                if (key > 0) {
                    val prev = keyStarts[key - 1] ushr 8
                    val prevLength = keyStarts[key - 1] and 255
                    var i = 0
                    while (i < minOf(length, prevLength) && bytes[prev + i] == bytes[start + i]) i++
                    if (i == length || (i < prevLength && bytes[prev + i] > bytes[start + i])) return null
                }
                keyStarts[key] = (start shl 8) or length
                offsets[key] = word
                while (true) {
                    val first = pos
                    while (pos < bytes.size && bytes[pos].toInt() != '|'.code && bytes[pos].toInt() != 10) pos++
                    if (pos == first || bytes[first].toInt() in 0..32 || bytes[pos - 1].toInt() in 0..32 ||
                        word - offsets[key] >= NineKeyCandidateRules.MAX_WORDS_PER_KEY) return null
                    // No String allocations during validation. Duplicate rows need the
                    // general parser to preserve first-occurrence order and bucket limits.
                    for (i in offsets[key] until word) {
                        if ((wordStarts[i] and 255) != pos - first) continue
                        var j = 0
                        while (j < pos - first && bytes[(wordStarts[i] ushr 8) + j] == bytes[first + j]) j++
                        if (j == pos - first) return null
                    }
                    if (pos - first > 255) return null
                    wordStarts[word++] = (first shl 8) or (pos - first)
                    if (pos == bytes.size || bytes[pos++].toInt() == 10) break
                }
                key++
            }
            offsets[key] = word
            val counts = IntArray(NineKeyCandidateRules.MAX_DIGITS + 1)
            for (i in 0 until key) counts[keyStarts[i] and 255]++
            val buckets = Array(counts.size) { IntArray(counts[it]) }
            counts.fill(0)
            for (i in 0 until key) {
                val length = keyStarts[i] and 255
                buckets[length][counts[length]++] = i
            }
            return NineKeyTable(
                PackedStrings(bytes, keyStarts, key),
                offsets,
                PackedStrings(bytes, wordStarts, word),
                buckets
            )
        }

        /** Build a table from `digits -> word` pairs; duplicate keys/words are dropped. */
        fun of(entries: Sequence<Pair<String, String>>): NineKeyTable {
            val valid = ArrayList<Pair<String, String>>()
            entries.forEach { (digits, word) ->
                if (digits.isEmpty() || word.isEmpty()) return@forEach
                if (!digits.all { it in '2'..'9' }) return@forEach
                if (digits.length < NineKeyCandidateRules.MIN_DIGITS ||
                    digits.length > NineKeyCandidateRules.MAX_DIGITS
                ) return@forEach
                valid.add(digits to word)
            }
            if (valid.isEmpty()) return EMPTY
            valid.sortWith(compareBy<Pair<String, String>> { it.first })
            val keys = ArrayList<String>(valid.size)
            val offsets = ArrayList<Int>(valid.size + 1)
            val words = ArrayList<String>(valid.size)
            for ((digits, word) in valid) {
                if (keys.isNotEmpty() && keys[keys.size - 1] == digits) {
                    val start = offsets[offsets.size - 1]
                    if (words.size - start >= NineKeyCandidateRules.MAX_WORDS_PER_KEY) continue
                    var duplicate = false
                    for (i in start until words.size) {
                        if (words[i] == word) {
                            duplicate = true
                            break
                        }
                    }
                    if (duplicate) continue
                    words.add(word)
                } else {
                    keys.add(digits)
                    offsets.add(words.size)
                    words.add(word)
                }
            }
            offsets.add(words.size)
            val keyArray = keys.toTypedArray()
            return NineKeyTable(
                keyArray.asList(),
                offsets.toIntArray(),
                words.toTypedArray().asList(),
                lengthBuckets(keyArray)
            )
        }

        /** Convenience for tests/diagnostics; the runtime path uses the sequence overload. */
        fun of(entries: Map<String, List<String>>): NineKeyTable = of(
            entries.asSequence().flatMap { (digits, words) ->
                words.asSequence().map { digits to it }
            }
        )
    }

    /** Number of digit runs in the table (diagnostics/tests). */
    val size: Int get() = keys.size

    /** Index of [digits] in the sorted keys array, or -1 when the table has no such run. */
    private fun search(digits: String): Int {
        var low = 0
        var high = keys.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val comparison = compareKey(mid, digits)
            when {
                comparison < 0 -> low = mid + 1
                comparison > 0 -> high = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    fun hasKey(digits: String): Boolean = search(digits) >= 0

    /**
     * Append at most [max] words of [digits] to [into] and return how many were appended. The
     * caller owns the destination list; a cached bucket (see 279) is replayed with the same
     * order and the same [max] truncation.
     */
    fun appendWords(
        digits: String,
        into: MutableList<String>,
        max: Int = NineKeyCandidateRules.MAX_WORDS_PER_KEY
    ): Int {
        if (max <= 0) return 0
        // 279：只有「候选条」这一档的调用值得缓存（32/8/64 条）。分段 DP 每帧会按几百个
        // 候选跨度查 max=3/4 的短桶，且跨度基本不重复；给它们建缓存只会每次 miss 时多分配
        // 一个 list，反而比原来的原地遍历慢，所以小 max 走原路径。
        if (max < MIN_CACHED_MAX) return appendWordsUncached(digits, into, max)
        val cacheKey = NineKeyCandidateCache.Key(digits, max)
        wordCache.get(cacheKey)?.let { cached ->
            // 与未缓存路径完全一致：不按 into 去重，只按 max 截断（缓存本身已截断）。
            var added = 0
            for (word in cached) {
                if (added >= max) break
                into.add(word)
                added++
            }
            return added
        }
        val index = search(digits)
        if (index < 0) {
            wordCache.put(cacheKey, emptyList())
            return 0
        }
        val end = offsets[index + 1]
        val slice = ArrayList<String>(minOf(max, end - offsets[index]))
        var i = offsets[index]
        while (i < end && slice.size < max) {
            slice.add(wordData[i])
            i++
        }
        wordCache.put(cacheKey, slice)
        for (word in slice) into.add(word)
        return slice.size
    }

    /** 小 `max` 的原路径：不分配中间列表。 */
    private fun appendWordsUncached(digits: String, into: MutableList<String>, max: Int): Int {
        val index = search(digits)
        if (index < 0) return 0
        val end = offsets[index + 1]
        var added = 0
        var i = offsets[index]
        while (i < end && added < max) {
            into.add(wordData[i])
            added++
            i++
        }
        return added
    }

    /**
     * Append prefixes of longer words whose initial code starts with [digits].
     *
     * The shipped index is keyed by word initials (`97767 = 战双帕弥什`), so a two-digit
     * abbreviation like `97` never matches the full word key. This walks the sorted keys that
     * start with the typed run and emits the first `digits.length` characters of their top word
     * (`97 → 战双`), which is what an abbreviation user expects.
     *
     * 258 walked the whole prefix run; E7.1 walks it *by key length*, longest first (see [byLength]).
     * Result order is unchanged: the old code collected every hit and then `sortByDescending` by key
     * length, which is a stable sort, so equal-length hits kept their ascending key order — exactly
     * what iterating `byLength[len]` in order reproduces. The walk stops as soon as `max` distinct
     * prefixes are ranked, so a one-digit run (25,964 keys) touches only a handful of keys.
     */
    fun appendPrefixWords(
        digits: String,
        into: MutableList<String>,
        max: Int = NineKeyCandidateRules.MAX_WORDS_PER_KEY
    ): Int {
        if (digits.isEmpty() || max <= 0) return 0
        // 256: 展开窗会对同一 buffer 反复请求（展开→收起→再展开），第二次起直接命中 LRU。
        val cacheKey = NineKeyCandidateCache.Key(digits, max)
        val cached = prefixCache.get(cacheKey)
        if (cached != null) return appendNew(cached, into, max)
        NineKeyPerf.noteMainThreadScan("index.appendPrefixWords")
        val startedAt = System.nanoTime()
        // E7.1: 从最长 key 长度往下遍历长度组，每组二分到第一个 >= digits 的位置，再沿前缀
        // 连续段前进 —— 只触碰真正的命中项，不再为一次按键扫 2.6 万个 key。凑够 max 条不同
        // 前缀即停，因为继续往后只可能是更短的 key（排序更靠后）。
        val ranked = ArrayList<String>(minOf(max, 8))
        val seen = HashSet<String>()
        var length = byLength.size - 1
        while (length > digits.length && ranked.size < max) {
            val bucket = byLength[length]
            if (bucket.isNotEmpty()) {
                var low = firstAtLeastIn(bucket, digits)
                while (low < bucket.size && ranked.size < max) {
                    val index = bucket[low]
                    startsWithCalls.incrementAndGet()
                    if (!matchesPrefix(index, digits)) break
                    // 只取更长 key 的首字缩写：97 -> 战双（97767 战双帕弥什）。
                    val word = wordData[offsets[index]]
                    val prefix = word.take(digits.length)
                    if (prefix.length == digits.length && seen.add(prefix)) ranked.add(prefix)
                    low++
                }
            }
            length--
        }
        NineKeyPerf.record(
            "index.prefixScan",
            (System.nanoTime() - startedAt) / 1_000_000L
        )
        if (ranked.isEmpty()) {
            prefixCache.put(cacheKey, emptyList())
            return 0
        }
        // Longer matched keys are more specific abbreviations; rank them first so a five-digit
        // key such as 97767 (战双帕弥什) wins over many shorter 97xx keys.
        prefixCache.put(cacheKey, ranked)
        return appendNew(ranked, into, max)
    }

    /** 256: appends the not-yet-present part of a ranked candidate list, returning how many. */
    private fun appendNew(ranked: List<String>, into: MutableList<String>, max: Int): Int {
        var added = 0
        for (prefix in ranked) {
            if (added >= max) break
            if (prefix in into) continue
            into.add(prefix)
            added++
        }
        return added
    }

    /**
     * First position in [bucket] whose key is >= [digits]. [bucket] holds indices into [keys] in
     * ascending key order (E7.1: the same probe `firstAtLeast` used to run over the whole keys
     * array, now scoped to one length group so nothing outside the group is touched).
     */
    private fun firstAtLeastIn(bucket: IntArray, digits: String): Int {
        var low = 0
        var high = bucket.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (compareKey(bucket[mid], digits) < 0) low = mid + 1 else high = mid
        }
        return low
    }

    /** Map view used by tests/diagnostics; allocates, never call it from a keystroke. */
    fun asMap(): Map<String, List<String>> {
        val map = LinkedHashMap<String, List<String>>(keys.size)
        val all = wordData
        for (i in keys.indices) {
            map[keys[i]] = all.subList(offsets[i], offsets[i + 1])
        }
        return map
    }

    /**
     * 259: 粗略估算这张表常驻堆的大小（对象头 + 字符数组 + 引用数组），用于报告里的内存
     * 上限对比；不追求精确，只用来比较 index/full 两张表谁更值得 mmap 或移出 assets。
     */
    fun approximateBytes(): Long {
        if (keys is PackedStrings && wordData is PackedStrings) {
            return keys.bytes.size + 4L * (keys.starts.size + wordData.starts.size) + 4L * (offsets.size + keys.size) +
                16L * byLength.size
        }
        var bytes = 64L // table object + arrays headers
        for (key in keys) bytes += STRING_OVERHEAD + 2L * key.length
        for (word in wordData) bytes += STRING_OVERHEAD + 2L * word.length
        bytes += 4L * (keys.size + 1) // offsets
        // E7.1: byLength 的 int 负载（每个 key 恰好一个下标）+ 每组一个数组头
        bytes += 4L * keys.size + 16L * byLength.size
        bytes += 4L * wordData.size // wordData reference array
        return bytes
    }

    /**
     * P2 只读诊断：桶数 / 总词数 / 最大桶长（`offsets` 已经是每个桶的起点，扫一遍差值即可）。
     * 只给 [NineKeyLexicon.diagnostics] 用，不在按键路径上；不改变加载与查询行为。
     */
    fun bucketStats(): NineKeyBucketStats {
        var maxBucket = 0
        for (i in keys.indices) {
            val length = offsets[i + 1] - offsets[i]
            if (length > maxBucket) maxBucket = length
        }
        return NineKeyBucketStats(keys.size, wordData.size, maxBucket)
    }

    /**
     * Visit every distinct word once, in table order.
     *
     * Used by the post-commit bigram prediction pass, which is deliberately not on the keystroke
     * path. The callback must not mutate the table.
     */
    fun forEachWord(action: (String) -> Unit) {
        var previous: String? = null
        for (word in wordData) {
            if (word == previous) continue
            previous = word
            action(word)
        }
    }
}
