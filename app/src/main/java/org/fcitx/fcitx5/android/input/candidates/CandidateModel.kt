// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/**
 * One candidate in the shared strip, independent of where it came from.
 * Local candidates carry a stable id; engine candidates carry their native index.
 */
data class Candidate(
    val text: String,
    val source: Source,
    val payload: Payload
) {
    enum class Source { ENGINE, LOCAL, PREDICTION }

    sealed interface Payload {
        data class Engine(val index: Int) : Payload
        data class Local(val id: String) : Payload
    }

    val isLocal: Boolean get() = source == Source.LOCAL
}

object CandidateMapping {
    fun local(texts: List<String>): List<Candidate> = texts.mapIndexed { index, text ->
        Candidate(text, Candidate.Source.LOCAL, Candidate.Payload.Local("local-$index-$text"))
    }

    fun engine(texts: Array<String>, nativeIndices: IntArray): List<Candidate> {
        require(texts.size == nativeIndices.size) { "texts and nativeIndices must align" }
        return texts.mapIndexed { index, text ->
            Candidate(text, Candidate.Source.ENGINE, Candidate.Payload.Engine(nativeIndices[index]))
        }
    }

    fun merged(localTexts: List<String>, engineTexts: Array<String>, engineIndices: IntArray): List<Candidate> {
        val local = local(localTexts)
        val seen = local.mapTo(HashSet()) { it.text }
        val engine = engine(engineTexts, engineIndices).filter { seen.add(it.text) }
        return local + engine
    }
}