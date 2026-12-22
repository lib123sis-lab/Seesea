/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.sentence

import org.fcitx.fcitx5.android.data.lm.*

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import org.fcitx.fcitx5.android.input.candidates.CandidateSyllableText
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import timber.log.Timber

/**
 * 26 键整句候选：把 `ni'hao` 这类多音节全拼用词级 bigram 解成「你好」并整句上屏。
 *
 * 每音节取字母读音一致的单字，再由 [SentenceDecoder]
 * 在词级 bigram 上做 beam 搜索。lattice 部分由 [PinyinLattice] 枚举同一字母串的多种合法音节
 * 切分（`xian` = `xi'an` / `xian`），逐条解码后按句子分数合并去重。
 *
 * 表未加载、音节数越界或任一音节无字时返回空表：宁可不给整句，也不给拼错的整句。
 */
internal object SentenceCandidates {

    private const val MIN_SYLLABLES = 2
    private const val MAX_SYLLABLES = 6
    private const val PER_SYLLABLE = 6
    private const val MAX_SENTENCES = 2

    /** At most this many lattice paths are decoded per keystroke. */
    private const val MAX_PATHS = 3

    private const val CACHE_SIZE = 64
    private val worker = Dispatchers.Default.limitedParallelism(1)

    /** Decoded results keyed by "lexiconGeneration|preedit"; avoids re-running the decoder on every keystroke. */
    private val cache = object : LinkedHashMap<String, List<String>>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean =
            size > CACHE_SIZE
    }

    private fun key(preedit: String?): String? = preedit?.takeIf { it.isNotBlank() }?.let {
        "${NineKeyLexicon.generation()}|$it"
    }

    /** Decode at most [MAX_SENTENCES] whole-sentence candidates for a multi-syllable preedit. */
    suspend fun decode(preedit: String): List<String> = withContext(worker) {
        val cacheKey = key(preedit) ?: return@withContext emptyList()
        synchronized(cache) { cache[cacheKey] }?.let { return@withContext it }
        val started = System.nanoTime()
        val result = decodeUncached(preedit, coroutineContext)
        ensureActive()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        if (elapsedMs >= 25) {
            Timber.i("sentence decode %dms inputLength=%d resultCount=%d", elapsedMs, preedit.length, result.size)
        }
        synchronized(cache) { cache[cacheKey] = result }
        result
    }

    private fun decodeUncached(raw: String, jobContext: CoroutineContext): List<String> {
        val letters = raw.lowercase().filter { it in 'a'..'z' }
        if (letters.length < 2) return emptyList()
        val lattice = PinyinLattice.segmentations(raw, NineKeySyllables.current())
        val primary = CandidateSyllableText.syllables(raw).orEmpty()
        val paths = ArrayList<List<String>>(MAX_PATHS)
        if (primary.isNotEmpty()) paths += primary
        for (path in lattice) {
            if (paths.size >= MAX_PATHS) break
            if (paths.none { it == path }) paths += path
        }
        if (paths.isEmpty()) return emptyList()

        val short = paths.any { it.size <= MAX_SYLLABLES }
        val words = if (letters.length <= 40 && (!short || paths.first().size in 4..6)) {
            val full = NineKeyLexicon.current()?.full ?: return emptyList()
            LongSentenceWords.decode(if (short) paths.filter { it.size <= MAX_SYLLABLES } else paths, full,
                org.fcitx.fcitx5.android.data.ranking.JiebaPos.current::has,
                { SingleSyllableChars.exactCharacters(it).firstOrNull() },
                WordBigramProvider.get()?.takeIf { it.isLoaded } ?: return emptyList(),
                { jobContext.ensureActive() })
        } else emptyList()
        if (!short) return words

        val provider = WordBigramProvider.get()?.takeIf { it.isLoaded } ?: return emptyList()
        if (NineKeyLexicon.current() == null) return emptyList()
        val neural = NeuralLm.get()
        val reranker = neural?.let { model ->
            SentenceReranker { words -> if (jobContext.isActive) model.score(words) ?: 0.0 else 0.0 }
        }
        val decoder = SentenceDecoder(provider, cache = LmCache.cache, reranker = reranker)

        val merged = LinkedHashMap<String, Decoded>()
        for (path in paths) {
            jobContext.ensureActive()
            if (path.size !in MIN_SYLLABLES..MAX_SYLLABLES) continue
            val slots = path.map { SingleSyllableChars.charsOf(it, PER_SYLLABLE) }
            if (slots.any { it.isEmpty() }) continue
            for (decoded in decoder.decode(slots)) {
                val previous = merged[decoded.text]
                if (previous == null || decoded.score > previous.score) merged[decoded.text] = decoded
            }
        }
        val decoded = merged.values.sortedByDescending { it.score }.map { it.text }
        return (words.take(1) + decoded + words.drop(1)).distinct().take(MAX_SENTENCES)
    }
}
