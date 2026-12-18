/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Read-only view over the bundled confusion tables (`corrector/same_pinyin.tsv` and
 * `corrector/same_stroke.tsv`).
 *
 * Both resources are strict UTF-8 TSV files with one `char<TAB>char` pair per line. The pair is
 * undirected, so the index stores both directions. Storage is a sorted `CharArray` of neighbours
 * plus a `Char -> [start, end)` index: the shipped tables need roughly 160 KiB, comfortably below
 * the 1 MiB budget, and every lookup is a binary search with no string allocation.
 *
 * Loading is best effort: a missing or malformed asset simply yields `null` (or an empty set for a
 * single bad table) and dictation keeps working with the old behaviour.
 */
internal class ConfusionSets private constructor(
    private val pinyinIndex: Index,
    private val strokeIndex: Index,
) {

    /** All characters that share a pronunciation with [c]; empty when the table has no entry. */
    fun samePinyin(c: Char): CharArray = pinyinIndex.lookup(c)

    /** All characters the table considers visually similar to [c]. */
    fun sameStroke(c: Char): CharArray = strokeIndex.lookup(c)

    /**
     * 1.0 for a same-pinyin pair, 0.5 for a same-stroke pair, 0.0 when the tables know no relation.
     * A character is its own homophone, so `similarity(c, c)` is 1.0.
     */
    fun similarity(a: Char, b: Char): Double {
        if (a == b) return SIMILARITY_PINYIN
        if (pinyinIndex.contains(a, b)) return SIMILARITY_PINYIN
        if (strokeIndex.contains(a, b)) return SIMILARITY_STROKE
        return 0.0
    }

    companion object {
        private const val PINYIN_ASSET = "corrector/same_pinyin.tsv"
        private const val STROKE_ASSET = "corrector/same_stroke.tsv"
        private const val SIMILARITY_PINYIN = 1.0
        private const val SIMILARITY_STROKE = 0.5

        @Volatile
        private var cached: ConfusionSets? = null

        @Volatile
        private var attempted = false

        /** Loads and caches both tables on the IO dispatcher; returns null when unavailable. */
        suspend fun load(context: Context): ConfusionSets? =
            withContext(Dispatchers.IO) { loadBlocking(context) }

        /**
         * Blocking variant for the existing lazy asset loader. Call from a background thread when
         * possible; the result is cached for the process lifetime.
         */
        internal fun loadBlocking(context: Context): ConfusionSets? {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                if (attempted) return null
                attempted = true
                return runCatching {
                    val pinyin = readAsset(context, PINYIN_ASSET)
                    val stroke = readAsset(context, STROKE_ASSET)
                    parse(pinyin, stroke)?.also { cached = it }
                }.getOrNull()
            }
        }

        /** The already loaded instance, if a background preload has finished. */
        internal fun cached(): ConfusionSets? = cached

        /** Clears the process cache (tests, or memory pressure). */
        internal fun clearCache() {
            synchronized(this) {
                cached = null
                attempted = false
            }
        }

        /** Test seam: parse two files, returning null when either file is missing. */
        internal fun loadFiles(pinyinFile: File, strokeFile: File): ConfusionSets? {
            if (!pinyinFile.isFile || !strokeFile.isFile) return null
            return runCatching {
                parse(pinyinFile.readText(), strokeFile.readText())
            }.getOrNull()
        }

        /**
         * Parses one or both tables. Invalid lines are ignored; when neither table contributes a
         * single pair the result is null so that callers can stay on the legacy path.
         */
        internal fun parse(pinyinText: String, strokeText: String): ConfusionSets? {
            val pinyin = Index.parse(pinyinText)
            val stroke = Index.parse(strokeText)
            if (pinyin.isEmpty && stroke.isEmpty) return null
            return ConfusionSets(pinyin, stroke)
        }

        /**
         * Downloaded pack first, bundled assets second. The installed rules can be removed at any
         * time, so a missing external file simply falls back to the APK copy.
         */
        private fun readAsset(context: Context, asset: String): String {
            return context.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    }

    /**
     * Sorted `(key, neighbour)` pairs, encoded as `key << 16 | neighbour`. Keys are deduplicated
     * into `keys` and each key's neighbours live in `values[offsets[i] until offsets[i + 1])`.
     */
    private class Index(
        private val keys: CharArray,
        private val offsets: IntArray,
        private val values: CharArray,
    ) {
        val isEmpty: Boolean get() = values.isEmpty()

        fun lookup(c: Char): CharArray {
            val index = keys.binarySearch(c)
            if (index < 0) return EMPTY
            return values.copyOfRange(offsets[index], offsets[index + 1])
        }

        fun contains(a: Char, b: Char): Boolean {
            val index = keys.binarySearch(a)
            if (index < 0) return false
            var low = offsets[index]
            var high = offsets[index + 1] - 1
            while (low <= high) {
                val middle = (low + high) ushr 1
                val candidate = values[middle]
                when {
                    candidate < b -> low = middle + 1
                    candidate > b -> high = middle - 1
                    else -> return true
                }
            }
            return false
        }

        companion object {
            private val EMPTY = CharArray(0)
            private const val HAN_START = '\u4e00'
            private const val HAN_END = '\u9fff'

            fun parse(text: String): Index {
                val encoded = ArrayList<Long>(text.length / 4)
                for (raw in text.lineSequence()) {
                    val line = raw.trimEnd('\r')
                    if (line.length != 3) continue
                    val tab = line.indexOf('\t')
                    if (tab != 1) continue
                    val first = line[0]
                    val second = line[tab + 1]
                    if (first !in HAN_START..HAN_END || second !in HAN_START..HAN_END) continue
                    if (first == second) continue
                    encoded.add(encode(first, second))
                    encoded.add(encode(second, first))
                }
                if (encoded.isEmpty()) return EmptyIndex
                val sorted = encoded.toLongArray()
                sorted.sort()

                var unique = 0
                for (i in sorted.indices) {
                    if (i == 0 || sorted[i] != sorted[i - 1]) {
                        sorted[unique++] = sorted[i]
                    }
                }

                var keyCount = 0
                var previousKey = -1L
                for (i in 0 until unique) {
                    val key = sorted[i] ushr 16
                    if (key != previousKey) {
                        keyCount++
                        previousKey = key
                    }
                }

                val keys = CharArray(keyCount)
                val offsets = IntArray(keyCount + 1)
                val values = CharArray(unique)
                var keyIndex = -1
                previousKey = -1L
                for (i in 0 until unique) {
                    val code = sorted[i]
                    val key = code ushr 16
                    if (key != previousKey) {
                        keyIndex++
                        keys[keyIndex] = Char(key.toInt())
                        offsets[keyIndex] = i
                        previousKey = key
                    }
                    values[i] = Char((code and 0xFFFF).toInt())
                }
                offsets[keyCount] = unique
                return Index(keys, offsets, values)
            }

            private fun encode(first: Char, second: Char): Long =
                (first.code.toLong() shl 16) or second.code.toLong()

            private val EmptyIndex = Index(CharArray(0), IntArray(1), CharArray(0))
        }
    }
}
