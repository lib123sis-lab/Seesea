/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * Fuzzy pinyin support for the nine-key keyboard.
 *
 * The DP segmentation works on exact syllable codes. Typing a syllable whose code differs from the
 * intended one (n/l, f/h, z/zh, ...) would otherwise yield no candidates, so this object produces
 * the alternative spellings that should be accepted for a matched syllable.
 *
 * The penalty is added to the candidate score instead of dropping the alternative, which keeps
 * exact matches ahead of fuzzy ones while still surfacing them.
 */
internal object NineKeyFuzzy {

    const val PENALTY = -1.5

    /**
     * 自适应门槛：精确候选已经够多时不再做模糊扩展。
     *
     * 模糊音只在「打了但没打准」时救场（n/l、f/h、z/zh、in/ing），精确命中充足时继续扩模糊
     * 只会往候选里掺读音不对的词，还白跑 4 段分割 × 变体数次索引查询（都在主线程）。
     */
    const val ENOUGH_EXACT_HITS = 8

    /** True 表示这次按键值得再跑一遍模糊召回。 */
    fun shouldExpand(exactHits: Int): Boolean = exactHits < ENOUGH_EXACT_HITS

    /**
     * 精确命中的**词**数：只要 [NineKeyRanking.Source.EXACT] 的多字词。
     *
     * 为什么不直接用候选总数：键盘在跑模糊之前已经灌进最多 32 条 PREFIX（t9-all 前缀表），
     * 总数几乎必然 ≥ 8，`shouldExpand(scored.size)` 于是恒为 false——模糊音实际上被关掉了。
     * 单字页（2 位码的 毒/度/独…）同理不计入：它是另一条通路，不代表「整词已打准」。
     */
    fun exactWordHits(sources: Map<String, NineKeyRanking.Source>): Int =
        sources.count { (word, source) ->
            source == NineKeyRanking.Source.EXACT && word.length >= 2
        }

    /**
     * 唯一入口：把「开关」和「精确命中是否稀疏」合在一起判。
     *
     * 只暴露这一个函数是故意的：上一版调用方写的是 `shouldExpand(scored.size)`，
     * 把被 32 条 PREFIX 灌满的总数传进来，模糊音实际被永久关掉。现在参数只有
     * `Map<String, Source>`，调用方无法再把「候选条数」误当成「精确词数」。
     */
    fun gate(enabled: Boolean, sources: Map<String, NineKeyRanking.Source>): Boolean =
        enabled && shouldExpand(exactWordHits(sources))

    /** Initial-only pairs; they change the digit code of a syllable (n=6/l=5, f=3/h=4). */
    private val INITIAL_PAIRS = listOf("n" to "l", "f" to "h")

    /** Pairs that only affect the final; they matter for full-syllable lookups. */
    private val FINAL_PAIRS = listOf(
        "in" to "ing",
        "en" to "eng",
        "an" to "ang",
        "ian" to "iang",
        "uan" to "uang",
        "v" to "u",
    )

    /** Initial digraphs that share the first digit with their short form (z/zh, c/ch, s/sh). */
    private val DIGRAPH_PAIRS = listOf("zh" to "z", "ch" to "c", "sh" to "s")

    /**
     * Alternative spellings of [syllable]: direct substitutions from every group, one at a time.
     * The original spelling is not included.
     */
    fun variants(syllable: String): List<String> {
        if (syllable.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for ((a, b) in DIGRAPH_PAIRS) {
            if (syllable.startsWith(a)) out += b + syllable.removePrefix(a)
            else if (syllable.startsWith(b)) out += a + syllable.removePrefix(b)
        }
        for ((a, b) in INITIAL_PAIRS) {
            if (syllable.startsWith(a)) out += b + syllable.removePrefix(a)
            else if (syllable.startsWith(b)) out += a + syllable.removePrefix(b)
        }
        for ((a, b) in FINAL_PAIRS) {
            if (syllable.endsWith(a)) out += syllable.removeSuffix(a) + b
            else if (syllable.endsWith(b)) out += syllable.removeSuffix(b) + a
        }
        out.remove(syllable)
        return out.toList()
    }

    /** Alternative initials strings: n/l and f/h toggled, one position at a time. */
    fun initialsVariants(initials: String): List<String> {
        if (initials.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (i in initials.indices) {
            val c = initials[i]
            val replacement = when (c) {
                'n' -> 'l'
                'l' -> 'n'
                'f' -> 'h'
                'h' -> 'f'
                else -> null
            } ?: continue
            out += initials.substring(0, i) + replacement + initials.substring(i + 1)
        }
        return out.toList()
    }

    /** True when [typed] and [actual] are fuzzy-equivalent in their initial or final. */
    fun isFuzzyEquivalent(typed: String, actual: String): Boolean {
        if (typed == actual) return false
        if (typed.isEmpty() || actual.isEmpty()) return false
        return variants(actual).contains(typed) || variants(typed).contains(actual)
    }
}
