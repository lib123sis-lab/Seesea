// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Sentence-level evidence, separate from permanent dictionary frequency.
 * Only inspect complete readings, using the already loaded lexicon. */
internal object QuestionReadings {
    private val subjects = listOf("zhe" to "这", "na" to "那")
    private val frames = listOf("" to "", "zheshi" to "这是", "nashi" to "那是") + subjects
    private val actions = mapOf("gan" to "干", "nong" to "弄", "zuo" to "做", "gao" to "搞")
    private val predicates = listOf("suan" to "算", "jiao" to "叫", "shi" to "是",
        "duan" to "段", "zhong" to "种", "jian" to "件")
    private val objects = listOf("shenme" to "什么", "sha" to "啥", "ma" to "嘛")
    // Expand only the first onset, and require a complete lexical predicate.
    private val verbs = mapOf("ch" to listOf("chi" to "吃", "chu" to "出", "chang" to "唱"),
        "sh" to listOf("shuo" to "说", "shang" to "上", "shui" to "睡"),
        "zh" to listOf("zhi" to "知", "zhu" to "住", "zhao" to "找"))
    private val classifiers = "段种件"
    private val categories = setOf("a", "an", "ad", "v", "vn", "n", "d")

    data class Choice(val word: String, val stem: String, val alternative: String? = null) {
        // Learning the winning reading must not disable cleanup of its backups.
        // A different personal or exact winner still owns the whole page.
        fun canOrder(first: String, protected: Boolean, promoted: String?, exact: List<String>) =
            first == word || (!protected && (promoted == null || promoted == word) &&
                (exact.isEmpty() || word in exact))

        // Keep the actual source position for native selection. New full readings
        // use two reserved auxiliary slots. Preserve order within each tier.
        fun order(text: List<String>, weak: (String) -> Boolean): List<Int> {
            val head = listOfNotNull(word, alternative)
            val order = head.mapIndexed { slot, value ->
                text.indexOf(value).takeIf { it >= 0 } ?: (-slot - 1)
            }
            val rest = text.indices.filter { text[it] !in head }
            val (later, first) = rest.partition { weak(text[it]) }
            val (prefixes, others) = first.partition { text[it] == stem }
            return order + prefixes + others + later
        }

        fun rank(words: Array<String>, ids: IntArray, base: Int, weak: (String) -> Boolean):
            Pair<Array<String>, IntArray> {
            require(words.size == ids.size)
            val order = order(words.asList(), weak)
            val ranked = Array(order.size) { i -> when (val source = order[i]) {
                -1 -> word
                -2 -> requireNotNull(alternative)
                else -> words[source]
            } }
            return ranked to IntArray(order.size) { i ->
                val source = order[i]
                if (source >= 0) ids[source] else base + source + 1
            }
        }

        fun weak(other: String): Boolean {
            if (other == word || other == alternative || other.length != word.length ||
                other.any { it !in '㐀'..'鿿' }) return false
            // In the same syllable budget a stranded numeral or classifier
            // must not occupy every visible backup. Keep literal prefixes.
            if (other.last() in "一个只以与和把被" || other.startsWith("吗")) return true
            if (word.endsWith("吗")) return !other.startsWith(stem) || !other.endsWith("吗")
            if (stem.endsWith("完")) return other.drop(2) == word.drop(2) && other[1] != '完'
            // A common marker alone does not license another noun. The caller
            // exempts dictionary words, personal entries and favorites.
            return true
        }
    }

    fun completedMeasure(code: String, first: String, words: (String) -> List<String>): Choice? {
        if (first.length !in 5..6 || first[1] != '完' || first[2] != '一' ||
            first[3] !in "句段首篇本场个件次杯顿张封道套份") return null
        val at = code.indexOf("wanyi")
        if (at !in 2..6 || first.drop(2) !in words(code.substring(at + 3))) return null
        return Choice(first, first.take(2))
    }

    // A learned question prefix can compete with a verb followed by 成.
    // Only recover an exact conversion verb and a separately attested unit.
    fun conversion(code: String, words: (String) -> List<String>, pos: (String) -> String?): Choice? {
        val at = code.indexOf("cheng")
        if (at < 5 || at + 9 > code.length) return null
        val verb = words(code.take(at)).singleOrNull {
            it.length == 2 && it.endsWith("算") && pos(it) == "v"
        } ?: return null
        val unit = words(code.substring(at + 5)).singleOrNull {
            it.length in 2..4 && it.last() in "币元镑里米克斤吨升秒分度" &&
                pos(it) in setOf("n", "nz", "q")
        } ?: return null
        return Choice(verb + "成" + unit, verb)
    }

    fun analyze(code: String, correct: Boolean, words: (String) -> List<String>,
                known: (String) -> Boolean, pos: (String) -> String?,
                adjacent: (Char, Char) -> Boolean): Choice? {
        if (code.length !in 5..26 || code.first() !in "znsmgc" ||
            code.any { it !in 'a'..'z' }) return null
        if (code.endsWith("mane")) {
            val action = actions[code.dropLast(4)] ?: return null
            if (known(action + "嘛呢") || known(action + "啥") || known(action + "什么"))
                return Choice(action + "嘛呢", action)
        }
        // A colloquial interrogative can share the noun licensed by another
        // interrogative. Evidence must include the whole noun, not just its last character.
        for ((start, pronoun) in frames) {
            if (!code.startsWith(start)) continue
            for ((key, marker) in objects) {
                if (!code.startsWith(key, start.length)) continue
                val tail = code.substring(start.length + key.length)
                if (tail.length < 3) continue
                fun licensed(noun: String) = noun.length in 2..4 && pos(noun)?.startsWith("n") == true &&
                    objects.any { known(it.second + noun.removeSuffix("儿")) }
                val exact = words(tail).distinct()
                // While editing the final er, require both the unmodified noun
                // and its dictionary-attested 儿 form. Never override a full word.
                val noun = if (tail.endsWith('e') && exact.isEmpty()) {
                    words(tail + "r").singleOrNull {
                        it.endsWith("儿") && licensed(it) && it.dropLast(1) in words(tail.dropLast(1))
                    }
                } else exact.singleOrNull(::licensed)
                if (noun == null) continue
                return Choice(pronoun + marker + noun, pronoun + marker)
            }
        }
        val particle = if (code.endsWith("ma")) "吗" else ""
        val end = if (particle.isEmpty()) code.length else code.length - 2
        val onset = code.take(2)
        if (particle.isNotEmpty() && onset in verbs) {
            val body = code.substring(2, code.length - 2)
            val rest = body.removeSuffix("le")
            if (rest.length >= 2 && rest[0] !in "aeiouv") {
                val matches = verbs.getValue(onset).flatMap { (full, verb) ->
                    words(full + rest).filter { it.startsWith(verb) && it.length in 2..4 }
                }.distinct()
                matches.singleOrNull()?.let { return Choice(it + if (body == rest) "吗" else "了吗", it) }
            }
        }
        for ((reading, subject) in subjects) {
            // Preserve the ordinary independent-initial path outside this pass.
            for (size in reading.length downTo 1) {
                if (size != reading.length && size != 1 && reading[size - 1] != 'h') continue
                if (!code.startsWith(reading.take(size))) continue
                for ((key, predicate) in predicates) {
                    if (particle.isEmpty() && predicate != "段") continue
                    if (!code.startsWith(key, size) || size + key.length + 3 > end) continue
                    val stem = subject + predicate
                    if (!known(stem)) continue
                    val tail = code.substring(size + key.length, end)
                    val complement = words(tail).firstOrNull { it.length in 2..4 && pos(it) in categories }
                        ?: continue
                    if (predicate[0] in classifiers && pos(complement) !in setOf("n", "vn", "an") &&
                        !(predicate == "段" && pos(complement) == "a")) continue
                    // A mixed onset + classifier + predicative adjective + 吗 is
                    // weaker than its unique adjacent verb. Retain the literal reading.
                    val neighbor = if (particle.isNotEmpty() && correct && size < reading.length && predicate[0] in classifiers &&
                        pos(complement) in setOf("a", "an")) predicates.singleOrNull { (other, verb) ->
                        verb[0] !in classifiers && key.drop(1) == other.drop(1) &&
                            adjacent(key.first(), other.first()) && known(subject + verb)
                    }?.second else null
                    val literal = stem + complement + particle
                    if (neighbor != null && pos(complement) == "a") {
                        val corrected = subject + neighbor
                        return Choice(corrected + complement + particle, corrected, literal)
                    }
                    return Choice(literal, stem, neighbor?.let { subject + it + complement + particle })
                }
            }
        }
        return null
    }
}
