// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import android.content.Context

/** One compiled source for the two keyboard layouts. Publication is atomic and off the key path. */
internal class SeeseaLexicon private constructor(
    val rows: List<String>,
    val daily: Map<String, List<String>>,
    val scores: Map<String, Int>,
    val supplementalInitials: Map<String, Set<String>>,
    private val titles: Map<String, String>,
    val places: Map<String, String>
) {
    companion object {
        const val MAX_PHRASE_LENGTH = 16
        @Volatile private var installed: SeeseaLexicon? = null
        // Consult only an already published dictionary on the input thread.
        fun knownTitle(code: String): String? = installed?.titles?.get(code)

        fun knownPlace(code: String): String? = installed?.places?.get(code)

        fun load(context: Context): SeeseaLexicon = installed ?: synchronized(this) {
            installed ?: context.assets.open("lexicon/readings.tsv").bufferedReader().useLines {
                parse(it)
            }.also { installed = it }
        }

        internal fun parse(lines: Sequence<String>): SeeseaLexicon {
            val rows = ArrayList<String>()
            val titles = HashMap<String, String>()
            val places = HashMap<String, String>()
            val daily = HashMap<String, MutableList<String>>()
            val supplemental = HashMap<String, MutableSet<String>>()
            val scores = HashMap<String, Int>()
            for (line in lines) {
                val fields = line.split('\t', limit = 5)
                require(fields.size == 5)
                val (word, reading, categories, sources, score) = fields
                // These master-derived rows are restricted to complete place questions.
                // Never add their initials, weights or homophones to either ordinary layout.
                if (sources == "zhwiki-place") {
                    places[reading.replace("'", "")] = word
                    continue
                }
                // Music-only titles never compete for the first slot or short spellings.
                if (word.length == 4 && sources == "music-vocabulary") {
                    titles.putIfAbsent(reading.replace("'", ""), word)
                }
                if (word.length !in 2..MAX_PHRASE_LENGTH || (sources == "music-vocabulary" && word.length > 2) ||
                    word.any { it !in '一'..'鿿' }) continue
                rows.add(line)
                val weight = score.toInt()
                if (weight > 0) scores[word] = weight
                if ("daily-vocabulary" in sources || "verified-vocabulary" in sources) {
                    val key = buildString {
                        for (part in reading.split('\'')) append("22233344455566677778889999"[part.first() - 'a'])
                    }
                    val list = daily.getOrPut(key) { ArrayList() }
                    // A literary name can also be a hot place name. Keep its initials searchable
                    // without counting that coincidence as evidence for automatic promotion.
                    val literaryOnly = key.length in 2..4 && sources == "verified-vocabulary" &&
                        categories.startsWith("文学·") && categories.split(',').all { it.startsWith("文学·") }
                    if (word !in list) {
                        list.add(word)
                        if (literaryOnly) supplemental.getOrPut(key) { HashSet() }.add(word)
                    } else if (!literaryOnly) {
                        // Either row order must preserve an established spelling in the same bucket.
                        supplemental[key]?.remove(word)
                    }
                }
            }
            require(rows.isNotEmpty())
            return SeeseaLexicon(rows, daily, scores, supplemental, titles, places)
        }
    }
}
