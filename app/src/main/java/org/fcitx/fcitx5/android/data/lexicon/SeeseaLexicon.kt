// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import android.content.Context

/** One compiled source for the two keyboard layouts. Publication is atomic and off the key path. */
internal class SeeseaLexicon private constructor(
    val rows: List<String>,
    val daily: Map<String, List<String>>,
    val scores: Map<String, Int>,
    private val titles: Map<String, String>
) {
    companion object {
        @Volatile private var installed: SeeseaLexicon? = null
        // Consult only an already published dictionary on the input thread.
        fun knownTitle(code: String): String? = installed?.titles?.get(code)

        fun load(context: Context): SeeseaLexicon = installed ?: synchronized(this) {
            installed ?: context.assets.open("lexicon/readings.tsv").bufferedReader().useLines {
                parse(it)
            }.also { installed = it }
        }

        internal fun parse(lines: Sequence<String>): SeeseaLexicon {
            val rows = ArrayList<String>()
            val titles = HashMap<String, String>()
            val daily = HashMap<String, MutableList<String>>()
            val scores = HashMap<String, Int>()
            for (line in lines) {
                val fields = line.split('\t', limit = 5)
                require(fields.size == 5)
                val (word, reading, _, sources, score) = fields
                // Music-only titles never compete for the first slot or short spellings.
                if (word.length == 4 && sources == "music-vocabulary") {
                    titles.putIfAbsent(reading.replace("'", ""), word)
                }
                if (word.length !in 2..16 || (sources == "music-vocabulary" && word.length > 2) ||
                    word.any { it !in '一'..'鿿' }) continue
                rows.add(line)
                val weight = score.toInt()
                if (weight > 0) scores[word] = weight
                if ("daily-vocabulary" in sources || "verified-vocabulary" in sources) {
                    val key = buildString {
                        for (part in reading.split('\'')) append("22233344455566677778889999"[part.first() - 'a'])
                    }
                    val list = daily.getOrPut(key) { ArrayList() }
                    if (word !in list) list.add(word)
                }
            }
            require(rows.isNotEmpty())
            return SeeseaLexicon(rows, daily, scores, titles)
        }
    }
}
