package org.fcitx.fcitx5.android.data.lm

import android.content.Context
import timber.log.Timber

/**
 * A tiny English word bigram table, built offline from the wiki corpus
 * (`tools/english/build_english_assets.mjs`). It is only consulted to reorder the English
 * suggestions for the previous complete word, never to invent new candidates.
 */
internal object EnglishBigram {

    private const val ASSET = "ranking/english-bigram.tsv"
    private const val MAX_NEXT = 6

    @Volatile
    private var table: Map<String, List<Pair<String, Double>>>? = null

    @Volatile
    private var loading = false

    fun following(previous: String) = table?.get(previous)?.take(3)?.map { it.first }.orEmpty()

    fun isLoaded(): Boolean = table != null

    fun load(context: Context) {
        if (table != null || loading) return
        synchronized(this) {
            if (table != null || loading) return
            loading = true
        }
        runCatching {
            val accumulated = HashMap<String, MutableList<Pair<String, Double>>>(8192)
            context.assets.open(ASSET).bufferedReader().useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith('#')) continue
                    val parts = line.split('\t')
                    if (parts.size != 3) continue
                    val previous = parts[0]
                    val next = parts[1]
                    val score = parts[2].toDoubleOrNull() ?: continue
                    if (previous.isEmpty() || next.isEmpty()) continue
                    accumulated.getOrPut(previous) { ArrayList(MAX_NEXT) }.add(next to score)
                }
            }
            val out = HashMap<String, List<Pair<String, Double>>>(accumulated.size)
            for ((previous, list) in accumulated) {
                out[previous] = list
                    .sortedByDescending { it.second }
                    .take(MAX_NEXT)
            }
            table = out
        }.onFailure { Timber.w(it, "english bigram load failed") }
        loading = false
    }

    /**
     * Stable reorder: candidates that follow [previous] with a known bigram keep a bonus,
     * everything else keeps the caller's order.
     */
    fun rank(previous: String?, candidates: List<String>): List<String> {
        if (previous.isNullOrBlank() || candidates.size <= 1) return candidates
        val dict = table ?: return candidates
        val nexts = dict[previous] ?: return candidates
        if (nexts.isEmpty()) return candidates
        val scores = HashMap<String, Double>(nexts.size)
        for ((word, score) in nexts) scores[word] = score
        return candidates
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<String>> { scores[it.value] ?: Double.NEGATIVE_INFINITY }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    val file = ASSET
}
