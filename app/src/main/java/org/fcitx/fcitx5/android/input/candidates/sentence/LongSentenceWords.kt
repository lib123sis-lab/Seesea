// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.sentence

import org.fcitx.fcitx5.android.data.lm.LmScores
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules

/** Long runs are decoded on the sentence worker. Match actual syllable boundaries,
 * not just digit collisions or the concatenated spelling. */
internal object LongSentenceWords {
    private data class Path(val text: String, val cost: Float, val singles: Int, val last: String, val hasWord: Boolean = false)

    // Function words are grammatical links, not isolated fragments. In particular,
    // reading a question particle as the highest frequency noun spoils the entire sentence.
    private val endings = mapOf("ma" to "吗", "ne" to "呢", "ba" to "吧", "ya" to "呀",
        "a" to "啊", "la" to "啦", "le" to "了", "o" to "哦")
    private val subjects = setOf("wo", "ni", "ta")
    private const val LINKS = "我你他她它这那是有不没在就都还也很想要能会把给让去来和的了过着吗呢吧啊呀啦哦"

    fun decode(paths: List<List<String>>, full: NineKeyFull, known: (String) -> Boolean,
               firstChar: (String) -> String?, lm: LmScores, checkActive: () -> Unit = {}): List<String> {
        // Respect the full-spelling bucket before proposing a dialogue interpretation.
        // A final "ma" in an attested name need not be a question particle.
        val first = paths.firstOrNull() ?: return emptyList()
        if (first.size <= 6 && full.spelledWords(first.joinToString(""), 1).isNotEmpty()) return emptyList()
        val results = mutableListOf<Path>()
        val memo = hashMapOf<String, List<String>>()
        for (path in paths.take(3)) {
            if (path.size !in 4..16) continue
            val dialogue = path.last() in endings || path.first() in subjects
            if (path.size < 7 && !dialogue) continue
            val beams = Array(path.size + 1) { mutableListOf<Path>() }
            beams[0].add(Path("", 0f, 0, ""))
            for (i in path.indices) {
                checkActive()
                val beam = beams[i].sortedBy { it.cost }.distinctBy { it.text }.take(3)
                if (beam.isEmpty()) continue
                for (end in i+1..minOf(i+4, path.size)) {
                    val single = end == i+1
                    val reading = path.subList(i, end).joinToString("'")
                    val words = if (single && end == path.size && reading in endings && firstChar(reading) != null) {
                        listOf(endings.getValue(reading))
                    } else memo.getOrPut(reading) {
                        if (single) listOfNotNull(firstChar(reading))
                        else full.exactEntries(NineKeyCandidateRules.encodeDigits(reading))
                            .asSequence().filter { it.second == reading }.map { it.first }
                            .filter { it.length == end-i && it.all { c -> c in '㐀'..'鿿' } }
                            .distinct().take(12).sortedByDescending { lm.unigram(it) + if (known(it)) 1f else 0f }.take(3).toList()
                    }
                    for ((rank, word) in words.withIndex()) {
                        val prior = lm.unigram(word)
                        val link = single && word.singleOrNull()?.let { it in LINKS } == true
                        if (single && !link && prior <= -6f) continue
                        for (prev in beam) {
                            val count = prev.singles + if (single && !link) 1 else 0
                            if (count > path.size / 3) continue
                            val pair = lm.bigram(prev.last, word)
                            // Zero means an unseen transition. Back off to the unigram.
                            val score = if (pair < 0f) pair else prior
                            val cost = prev.cost - score + rank * 0.15f +
                                if (link) 0.1f else if (single) 2f else if (known(word)) 0f else 1f
                            beams[end].add(Path(prev.text + word, cost, count, word, prev.hasWord || !single))
                        }
                    }
                }
            }
            // Do not synthesize a sentence from unrelated characters alone.
            results.addAll(beams.last().filter { it.hasWord })
        }
        return results.sortedBy { it.cost }.map { it.text }.distinct().take(2)
    }
}
