/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin

/**
 * 音节 → 单字索引，带一个 [CACHE_SIZE] 项的 LRU 排名缓存。
 *
 * 主表来自 `assets/pinyin/syllable-chars.tsv`（每行 `音节<TAB>字…`，音节不带声调，`ü` 按 26 键
 * 习惯写成 `v`）。构建脚本把 `handwriting/pinyin.tsv`（旧的单读音字源）、
 * `ninekey/t9-polyphone.tsv`（多音字全部读音）和 `usr/share/fcitx5/pinyin/t9-full.txt`
 * （词条里对齐好的无声调拼音）并成一张表，所以同一个字可能出现在多个音节下，而同一个音节里
 * 每个字只出现一次。
 *
 * 本类不碰 Android API：表解析、归一化、排名与缓存都能在 JVM 单测里直接构造。
 */
internal class SyllableCharIndex(
    val table: Map<String, List<String>>,
    private val cacheSize: Int = CACHE_SIZE,
) {

    private val cache = object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean =
            size > cacheSize
    }
    private var cacheGeneration = 0L

    // Ranking may outlive a trim or the first language model load. Do not hold
    // the cache lock while scoring, or publish a result into a newer generation.
    private inline fun cached(key: String, rank: () -> List<String>): List<String> {
        val generation = synchronized(cache) {
            cache[key]?.let {
                cacheHits++
                return it
            }
            cacheGeneration
        }
        val result = rank()
        synchronized(cache) {
            if (cacheSize > 0 && generation == cacheGeneration) cache[key] = result
        }
        return result
    }

    /** 命中缓存的次数；测试用它证明第二次查询没有重新排名。 */
    @Volatile
    var cacheHits: Int = 0
        private set

    // Build once with the in-memory syllable table. Include every reading of
    // a polyphone and abstain unless both sides have positive evidence.
    private val nasal = java.util.BitSet()
    private val lateral = java.util.BitSet()
    init {
        for ((key, words) in table) {
            val bits = when (key.firstOrNull()) {
                'n' -> nasal
                'l' -> lateral
                else -> continue
            }
            for (word in words) word.singleOrNull()?.let { bits.set(it.code) }
        }
    }

    fun conflictingInitial(typed: Char, expected: Char, other: Char): Boolean {
        if (expected == other || typed != 'n' && typed != 'l') return false
        val wanted = if (typed == 'n') nasal else lateral
        val alternate = if (typed == 'n') lateral else nasal
        return wanted[expected.code] && !wanted[other.code] && alternate[other.code]
    }

    fun hasReading(query: String): Boolean = table.containsKey(query)

    fun keys(): Set<String> = table.keys

    /** 未排序、未截断的整行；前缀/数字键补字要把同一音节的字全部摊开后再统一排名。 */
    fun all(query: String): List<String> = table[query].orEmpty()

    /**
     * [query] 对应的单字，按 [weight]（通常是 `WordBigram.unigram`）降序保留前 [limit] 个。
     *
     * 同一个 `(query, limit)` 的排名结果进 LRU；语言模型从「未加载」变成「已加载」时由调用方
     * [clearCache]，避免把无排名的旧结果留在缓存里。
     */
    fun chars(query: String, limit: Int, weight: (String) -> Float): List<String> {
        if (query.isEmpty() || limit <= 0) return emptyList()
        return cached("$limit|$query") {
            val all = table[query] ?: return emptyList()
            rankOnce(all, limit, weight)
        }
    }

    fun clearCache() = synchronized(cache) {
        cacheGeneration++
        cache.clear()
    }

    /**
     * 前缀补字（26 键单字母，D-04）：把**所有**以 [prefix] 开头的音节下的字摊开，按 [weight] 降序取前 [limit] 个。
     *
     * 池子按 [PREFIX_POOL_LIMIT] 封顶，但上限远大于真实表（415 个音节 × 每音节至多 8 字 ≈ 3300），
     * 所以不会像旧的 `if (chars.size > 200) break` 那样在排序之前就把高频字截在池外。
     * 结果进同一个 LRU，语言模型装/卸时由 [clearCache] 一并作废。
     */
    fun prefixChars(prefix: String, limit: Int, weight: (String) -> Float): List<String> {
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        return cached("p:$limit|$prefix") {
            val pool = LinkedHashSet<String>(64)
            for (reading in table.keys) {
                if (!reading.startsWith(prefix)) continue
                pool.addAll(table[reading].orEmpty())
                if (pool.size >= PREFIX_POOL_LIMIT) break
            }
            if (pool.isEmpty()) return emptyList()
            rankOnce(pool, limit, weight)
        }
    }

    internal fun cachedCount(): Int = synchronized(cache) { cache.size }

    companion object {
        // Keep the established top three. Use only attested characters from this reading:
        // the general POS table alone cannot disambiguate polyphonic characters.
        private val everyday = mapOf("hua" to "滑", "tang" to "躺", "xiang" to "像",
            "wan" to "碗", "shou" to "瘦", "jian" to "见", "jing" to "静", "dai" to "戴")

        // Written frequency is a tie-breaker within a reading, not evidence that
        // a common character uses its rare pronunciation (e.g. 会 under kuai).
        fun frequentBackups(words: List<String>, frequency: (String) -> Int, code: String = ""): List<String> {
            if (words.size < 5) return words
            val tail = words.drop(3).map { it to frequency(it).coerceIn(0, 10000) }
            // Protect curated fourth slots. Otherwise only displace a rare
            // fourth character when the same reading has strong frequency evidence.
            val fourth = tail.first()
            val promote = code.isNotEmpty() && everyday[code] != fourth.first &&
                fourth.second in 1..100 && tail.any { it.second >= 1000 }
            val fixed = if (promote) 3 else 4
            return words.take(fixed) + tail.drop(fixed - 3).sortedByDescending { it.second }.map { it.first }
        }

        fun commonHead(code: String, row: List<String>, attested: (String) -> Boolean): List<String> {
            val candidates = row.take(12)
            val head = candidates.take(3).toMutableList()
            everyday[code]?.takeIf { it in candidates && it !in head }?.let(head::add)
            // The previous six-item cut left even the seventh common character
            // behind unrestricted native alternatives. Preserve order within tiers.
            val rest = candidates.drop(3).filterNot(head::contains)
            val (common, other) = rest.partition(attested)
            return head + common + other.take((6 - head.size - common.size).coerceAtLeast(0))
        }

        /** Keep stable tie order while avoiding repeated model reads from the sort comparator. */
        internal fun rankOnce(chars: Collection<String>, limit: Int, scorer: (String) -> Float): List<String> {
            if (limit <= 0) return emptyList()
            if (chars.size <= 1) return chars.take(limit)
            // Large pools (e.g. j) only need six winners. Keep a stable descending
            // window without allocating a pair per character or sorting the whole pool.
            if (limit > 32) return chars.map { it to scorer(it) }
                .sortedByDescending { it.second }.take(limit).map { it.first }
            val capacity = minOf(chars.size, limit)
            val scores = FloatArray(capacity)
            val best = ArrayList<String>(capacity)
            for (word in chars) {
                val score = scorer(word)
                var at = best.size
                while (at > 0 && score.compareTo(scores[at - 1]) > 0) at--
                if (at == capacity) continue
                if (best.size == capacity) best.removeAt(capacity - 1)
                if (at < best.size) scores.copyInto(scores, at + 1, at, best.size)
                scores[at] = score
                best.add(at, word)
            }
            return best
        }

        const val CACHE_SIZE = 64

        /** 前缀补字的候选池上限；真实表约 3300 条，这个上限只防异常数据把内存撑爆。 */
        const val PREFIX_POOL_LIMIT = 4096

        private const val HEADER = '#'
        private const val DIAERESIS = '\u0308'

        /** 读音归一：去掉声调调号，`ü` 写成 26 键惯用的 `v`（`lǜ -> lv`，`nǚ -> nv`）。 */
        fun normalizeReading(reading: String): String {
            if (reading.all { it in 'a'..'z' }) return reading
            val decomposed = java.text.Normalizer.normalize(reading, java.text.Normalizer.Form.NFD)
            val out = StringBuilder(decomposed.length)
            for (raw in decomposed) {
                if (raw == DIAERESIS) {
                    // NFD 把分音符放在基字母之后，所以改写已写出的那个字母：nǚ -> nv。
                    if (out.isNotEmpty() && out[out.length - 1] == 'u') {
                        out.setCharAt(out.length - 1, 'v')
                    } else {
                        out.append('v')
                    }
                    continue
                }
                if (Character.getType(raw) == Character.NON_SPACING_MARK.toInt()) continue
                when {
                    raw in 'a'..'z' -> out.append(raw)
                    raw in 'A'..'Z' -> out.append(raw.lowercaseChar())
                }
            }
            return out.toString()
        }

        /** 解析 `音节<TAB>字…`：忽略注释、空行和坏行；同一音节内的字去重并保持文件顺序。 */
        fun parseTable(lines: Sequence<String>): Map<String, List<String>> {
            val out = LinkedHashMap<String, LinkedHashSet<String>>()
            for (raw in lines) {
                val line = raw.trimEnd('\r')
                if (line.isEmpty() || line[0] == HEADER) continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val key = line.substring(0, tab).trim()
                if (key.isEmpty() || key.any { it !in 'a'..'z' }) continue
                val chars = out.getOrPut(key) { LinkedHashSet(16) }
                for (ch in line.substring(tab + 1)) if (isHan(ch)) chars += ch.toString()
            }
            return out.mapValues { (_, chars) -> chars.toList() }.filterValues { it.isNotEmpty() }
        }

        /**
         * 旧字源的回退索引：`handwriting/pinyin.tsv` 的 `字<TAB>读音`（带声调）。
         *
         * 退路不把 `ü` 写成 `v`，保持与扩容前完全一致的键（`lǜ -> lu`），这样资源缺失时行为不变。
         */
        fun legacyIndex(readings: Map<Char, String>): Map<String, List<String>> {
            val out = LinkedHashMap<String, LinkedHashSet<String>>()
            for ((char, reading) in readings) {
                val key = PinyinLetters.normalize(reading)
                if (key.isEmpty()) continue
                out.getOrPut(key) { LinkedHashSet(8) } += char.toString()
            }
            return out.mapValues { (_, chars) -> chars.toList() }
        }

        /** 主表为空或解析失败时退回旧字源；两者都空则得到空表。 */
        fun choose(
            primary: Map<String, List<String>>?,
            legacy: () -> Map<String, List<String>>,
        ): Map<String, List<String>> = primary?.takeIf { it.isNotEmpty() } ?: legacy()

        private fun isHan(ch: Char): Boolean =
            ch in '\u3400'..'\u4dbf' || ch in '\u4e00'..'\u9fff' || ch in '\uf900'..'\ufaff' || ch == '\u3007'
    }
}
