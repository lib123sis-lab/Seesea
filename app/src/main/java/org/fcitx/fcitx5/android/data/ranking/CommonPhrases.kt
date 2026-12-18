/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import java.io.InputStream

/**
 * Item B follow-up: the hand-curated colloquial phrase table for the 26-key strip.
 *
 * The engine's own vocabulary is a written-language dictionary, so a user typing `xingba` only gets
 * `星爸 / 辛巴 / 新八` while the phrase they meant — `行吧` — is missing. `assets/ranking/common-phrases.tsv`
 * now lists those everyday combinations as `pinyin<TAB>word` (337 lines, no header, UTF-8, LF), and
 * this object is the read side the candidate layer injects them from.
 *
 * The table is loaded once from a caller-provided stream (the keyboard passes
 * `assets.open(name)`; tests pass a `ByteArrayInputStream`) and is then read-only, so every lookup
 * from the candidate path is a plain map read with no IO and no allocation beyond the returned list.
 * [MAX_PER_PINYIN] keeps one noisy pinyin from flooding the strip; the order is the file order, which
 * is why the most idiomatic phrase is written first.
 *
 * Lookup keys are normalised the same way the aligner normalises readings — lowercase, tone marks
 * dropped, `ü` folded to `v`, separators (`'`, space, `|`, tab, `·`) removed — so `xingba`,
 * `xing'ba`, `XING BA` and `xíngbā` all hit the same entry. Characters that are not letters are
 * dropped rather than rejected, which keeps a stray engine separator from missing the table.
 */
object CommonPhrases {

    /** Shipping asset name, relative to `assets/`. */
    const val ASSET = "ranking/common-phrases.tsv"

    /** At most this many words are kept per pinyin, in file order. */
    const val MAX_PER_PINYIN = 4

    /** Immutable snapshot: the index plus the word set used by [contains]. */
    private class Table(
        val byPinyin: Map<String, List<String>>,
        val words: Set<String>,
    )

    private val lock = Any()

    /** Set once the first [load] finished, successfully or not; [load] is a no-op afterwards. */
    @Volatile
    private var loaded = false

    /** Published only after the table is fully built, so readers never see a partial index. */
    @Volatile
    private var table: Table? = null

    /** True once [load] ran, even when the asset was missing. */
    fun isLoaded(): Boolean = loaded

    /** Number of distinct pinyin keys currently indexed. */
    val pinyinCount: Int get() = table?.byPinyin?.size ?: 0

    /** Number of distinct words currently indexed. */
    val wordCount: Int get() = table?.words?.size ?: 0

    /**
     * Read [ASSET] through [source] and build the index.
     *
     * The first call wins: later calls are ignored until [clear], which keeps the keyboard from
     * re-parsing a 12 KB asset on every warmup. A missing or unreadable asset simply leaves an
     * empty table — lookups keep returning empty lists, and nothing on the key path can throw.
     */
    fun load(source: (String) -> InputStream) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val parsed = runCatching {
                source(ASSET).bufferedReader(Charsets.UTF_8).useLines { parse(it) }
            }.getOrNull()
            table = parsed ?: Table(emptyMap(), emptySet())
            loaded = true
        }
    }

    /** Words for [pinyin] in file order, at most [MAX_PER_PINYIN]; empty when unknown. */
    fun lookup(pinyin: String): List<String> {
        val key = normalize(pinyin)
        if (key.isEmpty()) return emptyList()
        return table?.byPinyin?.get(key).orEmpty()
    }

    /** True when the table knows [word] under any pinyin. */
    fun contains(word: String): Boolean {
        if (word.isEmpty()) return false
        return table?.words?.contains(word) ?: false
    }

    /** Drop the table so a later [load] can rebuild it (tests, and a language-pack change). */
    fun clear() {
        synchronized(lock) {
            table = null
            loaded = false
        }
    }

    /** Lookup-key normalisation; exposed for tests so they can assert the exact key shape. */
    internal fun normalize(pinyin: String): String = SyllableAligner.normalizeReading(pinyin)

    private fun parse(lines: Sequence<String>): Table {
        val byPinyin = LinkedHashMap<String, MutableList<String>>(512)
        val words = LinkedHashSet<String>(512)
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab >= line.lastIndex) continue
            val key = normalize(line.substring(0, tab))
            val word = line.substring(tab + 1).substringBefore('\t').trim()
            if (key.isEmpty() || word.isEmpty()) continue
            words += word
            val bucket = byPinyin.getOrPut(key) { ArrayList(MAX_PER_PINYIN) }
            if (bucket.size >= MAX_PER_PINYIN) continue
            if (bucket.contains(word)) continue
            bucket += word
        }
        if (byPinyin.isEmpty()) return Table(emptyMap(), emptySet())
        val frozen = LinkedHashMap<String, List<String>>(byPinyin.size)
        for ((key, bucket) in byPinyin) frozen[key] = bucket.toList()
        return Table(frozen, words.toSet())
    }
}
