// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import java.io.DataInputStream
import java.io.InputStream

/** Immutable sorted UTF-8 entries. Decode only the rows touched by the search. */
internal class CodeTable(stream: InputStream) {
    private val offsets: IntArray
    private val bytes: ByteArray
    init {
        DataInputStream(stream.buffered()).use { data ->
            val n = data.readInt()
            require(n in 2..1000000)
            offsets = IntArray(n) { data.readInt() }
            require(offsets.first() == 0 && offsets.last() in 1..32_000_000)
            bytes = ByteArray(offsets.last()).also(data::readFully)
        }
    }

    // ASCII stroke codes, UTF-8 labels. Avoid allocating a row at each bisection.
    fun exactStroke(key: String): List<String> {
        var lo = 0
        var hi = offsets.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            var pos = offsets[mid]
            var i = 0
            while (pos < offsets[mid + 1] && i < key.length && bytes[pos].toInt() == key[i].code) {
                pos++
                i++
            }
            if (pos >= offsets[mid + 1]) return emptyList()
            val diff = bytes[pos].toInt() - (key.getOrNull(i) ?: '\t').code
            if (diff == 0) return row(mid).substringAfter('\t').split('\t')
            if (diff < 0) lo = mid + 1 else hi = mid
        }
        return emptyList()
    }

    companion object {
        private var strokes = java.lang.ref.WeakReference<CodeTable>(null)

        @JvmStatic @Synchronized
        fun sharedStrokes(open: java.util.concurrent.Callable<InputStream>): CodeTable =
            strokes.get() ?: CodeTable(open.call()).also { strokes = java.lang.ref.WeakReference(it) }
    }

    private fun row(i: Int) = String(bytes, offsets[i], offsets[i+1]-offsets[i], Charsets.UTF_8)

    fun lookup(key: String, prefixes: Boolean = true, accept: (String) -> Boolean = { true }): List<String> {
        if (key.isEmpty()) return emptyList()
        var lo = 0
        var hi = offsets.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (row(mid).substringBefore('\t') < key) lo = mid + 1 else hi = mid
        }
        val results = linkedSetOf<String>()
        val ceiling = minOf(lo + 256, offsets.lastIndex)
        // Shape tables are sorted lexically by code, then by upstream weight
        // within each row. Keep exact ties in that order and prefer nearer
        // completions before a long branch fills the page.
        val pending = sortedMapOf<Int, MutableList<String>>()
        while (lo < ceiling && results.size < 32) {
            val entry = row(lo++)
            val code = entry.substringBefore('\t')
            if (code != key && (!prefixes || !code.startsWith(key))) break
            if (code == key) entry.substringAfter('\t').split('\t').filterTo(results, accept)
            else pending.getOrPut(code.length) { ArrayList() }.add(entry)
        }
        for (rows in pending.values) for (entry in rows) {
            if (results.size >= 32) return results.toList()
            entry.substringAfter('\t').split('\t').filterTo(results, accept)
        }
        return results.toList()
    }

    fun japanese(kana: String): List<String> {
        val exact = lookup(kana, false)
        val choices = linkedSetOf(kana)
        choices.addAll(exact.take(4))
        choices.add(EastAsianText.katakana(kana))
        if (kana.length >= 3) choices.addAll(JapanesePhrase.convert(kana) { lookup(it, false) })
        choices.addAll(exact)
        return choices.toList()
    }
}
