// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

/** Disambiguate figurative terms in metrical lines, never in ordinary prose or explicit glossary requests. */
internal object ClassicalReading {
    private val verse = Regex("[一-龥]{5}|[一-龥]{7}")
    private val clauses = Regex("[，。！？；、,!?;]+")
    private val readings = mapOf(
        "无边落木" to "无边无际的飘落树叶", "萧萧下" to "沙沙作响地落下",
        "落霞" to "傍晚的彩霞", "孤鹜" to "孤飞的野鸭",
        "先天下之忧而忧" to "在天下人忧虑之前就先忧虑",
        "滚滚长江东逝水" to "长江水滚滚向东流去",
        "霜鬓" to "两鬓的白发", "霜鬢" to "兩鬢的白髮",
    )

    fun isVerse(text: String): Boolean {
        if (readings.keys.none { it in text }) return false
        val lines = text.split(clauses).map(String::trim).filter(String::isNotEmpty)
        return lines.isNotEmpty() && lines.all { verse.matches(it) }
    }

    fun expand(text: String): String {
        if (!isVerse(text)) return text
        return readings.entries.fold(text) { value, (word, meaning) ->
            when {
                word !in value -> value
                word == "霜鬓" && "繁霜鬓" in value -> value.replace("繁霜鬓", "使两鬓的白发增多")
                word == "霜鬢" && "繁霜鬢" in value -> value.replace("繁霜鬢", "使兩鬢的白髮增多")
                else -> value.replace(word, meaning)
            }
        }
    }
}
