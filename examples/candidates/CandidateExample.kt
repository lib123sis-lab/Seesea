// SPDX-License-Identifier: LGPL-2.1-or-later
package seesea.example

import org.fcitx.fcitx5.android.data.pinyin.NineKeyPinyinModel
import org.fcitx.fcitx5.android.data.ranking.PartialCommitJoiner

/** Supply an app-local dictionary; keep each editor's input state separate. */
fun interface Dictionary {
    fun find(reading: String): List<String>
}

fun candidates(code: String, reading: String, dictionary: Dictionary): List<String> {
    if (reading !in NineKeyPinyinModel.syllables() || NineKeyPinyinModel.encode(reading) != code) {
        return emptyList()
    }
    return dictionary.find(reading).filter { it.isNotBlank() }.distinct()
}

fun main() {
    val words = mapOf("ni" to listOf("你", "泥", "你"), "mi" to listOf("米"))
    val dictionary = Dictionary { words[it].orEmpty() }
    check(candidates("64", "ni", dictionary) == listOf("你", "泥"))
    check(candidates("64", "mi", dictionary) == listOf("米"))
    check(candidates("64", "hao", dictionary).isEmpty())
    val joiner = PartialCommitJoiner()
    check(joiner.resolve("陈", "chenlong", 1000L) == null)
    val joined = checkNotNull(joiner.resolve("隆", "long", 1100L))
    check(joined.word == "陈隆" && joined.code == "chenlong")
    println("PASS 64 -> ni / mi, chenlong -> 陈隆")
}
