// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import java.util.TreeSet

/** Mutable inverted indexes. Caller holds the owning ranker's lock for every access. */
class LearnedWordIndex {
    data class Key(val code: String, val word: String)

    class Row(var count: Double, var lastUsedMs: Long, var taps: Int = 0) {
        // Alias writes and automatic commits change usage time, not explicit choice recency.
        var lastTapMs: Long = 0L
        fun recentTaps(now: Long) = if (now - lastTapMs in 0L..30L * 86400000L) taps else 0
    }
    private val selectedByWord = HashMap<String, MutableSet<Row>>()
    private val table = LinkedHashMap<Key, Row>()
    val rows: Map<Key, Row> get() = table

    /**
     * 258: 读取不再遍历整个 [rows] 找相关 code。`code -> rows` 倒排 + 有序 code 集合让一次
     * `reorder` 只碰"当前 code 的前缀族"和"以当前 code 为前缀的扩展 code"，行数 8k 时从
     * O(rows × candidates) 降到 O(related rows × candidates)。
     */
    private val rowsByCode = HashMap<String, ArrayList<Key>>()
    private val codesInUse = TreeSet<String>()

    fun clear() {
        table.clear()
        rowsByCode.clear()
        selectedByWord.clear()
        codesInUse.clear()
    }

    fun rememberTap(word: String, row: Row) {
        selectedByWord.getOrPut(word) { mutableSetOf() }.add(row)
    }

    fun keysFor(code: String): List<Key>? = rowsByCode[code]

    // Only promote words the current decoder has already recalled. Aliases and automatic
    // commits contribute to the regular score, but never count as another explicit tap.
    /** Only consult after the caller verifies the word against the typed initials. */
    fun repeatedAcrossSpellings(word: String, now: Long): Boolean {
        var taps = 0
        for (row in selectedByWord[word] ?: return false) {
            taps += row.recentTaps(now)
            if (taps >= 2) return true
        }
        return false
    }

    fun sharedMove(words: List<String>, code: String, now: Long): Pair<Int, Int>? {
        var best = -1
        var bestTime = Long.MIN_VALUE
        var target = 2
        for (index in words.indices) {
            val matches = selectedByWord[words[index]] ?: continue
            var count = 0
            var time = Long.MIN_VALUE
            for (row in matches) {
                val recent = row.recentTaps(now)
                if (recent == 0) continue
                count += recent
                time = maxOf(time, row.lastTapMs)
            }
            if (count == 0 || (count == 1 && now - time > 7L * 86400000L)) continue
            // A learned prefix is not evidence for the rest of a longer phrase.
            // Only deliberate taps under this exact spelling can displace the
            // complete phrase. Keep cross-layout learning for actual peers.
            val prefix = code.isNotBlank() && index > 0 && words.first().startsWith(words[index])
            val taps = if (prefix) rows[Key(code, words[index])]?.recentTaps(now) ?: 0 else count
            val slot = if (taps >= 2) 0 else 1
            if (slot < target || (slot == target && time > bestTime)) {
                best = index
                bestTime = time
                target = slot
            }
        }
        return if (best > target) best to target else null
    }

    /**
     * 258: every stored code that is `related` to [code] — equal, a prefix of it, or an extension
     * of it. Prefixes are probed directly (at most code length lookups); extensions are read from
     * the sorted code set, so the scan is bounded by the number of codes starting with [code].
     */
    fun relatedCodesLocked(code: String): List<String> {
        if (codesInUse.isEmpty()) return emptyList()
        val result = ArrayList<String>(4)
        if (code in codesInUse) result += code
        for (length in 1 until code.length) {
            val prefix = code.substring(0, length)
            if (prefix in codesInUse) result += prefix
        }
        var next = codesInUse.ceiling(code)
        while (next != null && next.startsWith(code)) {
            if (next != code) result += next
            next = codesInUse.higher(next)
        }
        return result
    }

    /** Insertion must go through here so the 258 inverted index stays in sync. */
    fun addRowLocked(key: Key, row: Row) {
        table[key] = row
        rowsByCode.getOrPut(key.code) { ArrayList(2) }.add(key)
        codesInUse.add(key.code)
    }

    /** Removal must go through here so the 258 inverted index stays in sync. */
    fun removeRowLocked(key: Key) {
        val removed = table.remove(key) ?: return
        selectedByWord[key.word]?.let { if (it.remove(removed) && it.isEmpty()) selectedByWord.remove(key.word) }
        val keys = rowsByCode[key.code] ?: return
        keys.remove(key)
        if (keys.isEmpty()) {
            rowsByCode.remove(key.code)
            codesInUse.remove(key.code)
        }
    }
}
