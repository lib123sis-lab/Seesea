// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import kotlin.math.abs

/** Index of dictionary readings. Never stores a query or an editor context. */
internal class CorrectionSearch(rows: Sequence<String>) {
    private data class Form(val word: String, val code: String, val kind: Int, val frequency: Int,
                            val letters: Long, val digits: Long)
    private val byLength = Array(65) { ArrayList<Form>() }
    private val keyDigits = "22233344455566677778889999"
    private fun symbol(c: Char, nine: Boolean) = if (nine) keyDigits[c - 'a'] else c
    private fun mask(code: String, nine: Boolean): Long {
        var bits = 0L
        var last = 0
        for (i in code.indices) {
            val n = symbol(code[i], nine).code
            if (i > 0) bits = bits or (1L shl ((last * 29 + n) and 63))
            last = n
        }
        return bits
    }

    init {
        for (row in rows) {
            val fields = row.split('\t')
            val word = fields[0]
            val syllables = fields.getOrNull(1)?.split('\'', ' ') ?: continue
            if (word.length < 2 || word.length != syllables.size ||
                syllables.any { it.isEmpty() || it.any { c -> c !in 'a'..'z' } }) continue
            val freq = fields.getOrNull(4)?.toIntOrNull() ?: 0
            val verifiedInitial = fields.getOrNull(2)?.contains("常用词简拼") == true
            fun add(code: String, kind: Int) {
                if (code.length in 3..64)
                    byLength[code.length].add(Form(word, code, kind,
                        if (kind == 1 && verifiedInitial) freq * 4 else freq, mask(code, false), mask(code, true)))
            }
            val full = syllables.joinToString("")
            add(full, 0)
            if (word.length >= 4) {
                val initials = buildString { syllables.forEach { append(it.first()) } }
                add(initials, 1)
                if (syllables.first().length > 1) add(syllables.first() + initials.drop(1), 2)
                if (syllables.last().length > 1) add(initials.dropLast(1) + syllables.last(), 2)
            }
        }
    }

    // A bounded optimal-string-alignment matrix. One swap costs one edit.
    // Use one scratch buffer per query; no substring allocation in the inner loop.
    private class Distance(val text: String, val limit: Int) {
        private val width = 66
        private val matrix = IntArray(width * width) { limit + 1 }
        init {
            for (i in 0..limit) { matrix[i] = i; matrix[i * width] = i }
        }
        fun edits(form: String, nine: Boolean, keys: String): Int {
            for (i in 1..text.length) {
                val row = i * width
                var best = limit + 1
                for (j in maxOf(1, i - limit)..minOf(form.length, i + limit)) {
                    val b = if (nine) keys[form[j-1] - 'a'] else form[j-1]
                    val at = row + j
                    var cost = minOf(matrix[at - width] + 1, matrix[at-1] + 1,
                        matrix[at - width - 1] + if (text[i-1] == b) 0 else 1)
                    if (i > 1 && j > 1 && text[i-2] == b &&
                        text[i-1] == (if (nine) keys[form[j-2] - 'a'] else form[j-2]))
                        cost = minOf(cost, matrix[at - 2 * width - 2] + 1)
                    matrix[at] = cost
                    best = minOf(best, cost)
                }
                if (best > limit) return best
            }
            return matrix[text.length * width + form.length]
        }

        // Only unambiguous substitutions are learnable. Never infer a slip
        // from a missing key, transposition or ambiguous alignment.
        fun substitutions(target: String): List<Int> {
            var i = text.length
            var j = target.length
            val positions = ArrayList<Int>()
            while (i > 0 && j > 0) {
                val at = i * width + j
                val cost = matrix[at]
                if (text[i-1] == target[j-1] && matrix[at-width-1] == cost) { i--; j--; continue }
                if (i > 1 && j > 1 && text[i-2] == target[j-1] && text[i-1] == target[j-2] &&
                    matrix[at-2*width-2] + 1 == cost) { i -= 2; j -= 2; continue }
                if (matrix[at-width] + 1 == cost) { i--; continue }
                if (matrix[at-1] + 1 == cost) { j--; continue }
                positions.add((i-1) * 128 + target[j-1].code)
                i--; j--
            }
            return positions
        }
    }

    fun find(code: String, weights: (Int, Char) -> Int, previous: String? = null,
             policy: CorrectionPolicy = CorrectionPolicy(), checkActive: () -> Unit = {}): List<AdaptiveCorrection.Hit> {
        if (code.length !in 3..64) return emptyList()
        val nine = code[0].isDigit()
        if (code.any { if (nine) it !in '2'..'9' else it !in 'a'..'z' }) return emptyList()
        val limit = budget(code.length)
        val direct = search(code, nine, weights, previous, policy, checkActive)
        // A question particle or introductory clause is useful context, not
        // three typos at the end of an otherwise complete sentence. Keep the
        // boundary literal and align only the independently attested clause.
        if (code.length < 12 || direct.any { it.strong && it.edits == 1 }) return direct
        for ((spelling, part) in frames) {
            val suffix = part.length == 1
            val key = if (nine) NineKeyCandidateRules.encodeDigits(spelling) else spelling
            if (if (suffix) !code.endsWith(key) else !code.startsWith(key)) continue
            val start = if (suffix) 0 else key.length
            val end = if (suffix) code.length - key.length else code.length
            if (end - start < 9) continue
            val inner = search(code.substring(start, end), nine,
                { i, c -> weights(i + start, c) }, if (suffix) previous else part, policy, checkActive)
            val best = inner.firstOrNull() ?: continue
            if (!best.strong || best.abbreviated || best.word.length < 4 || best.edits > limit ||
                best.word.last() in "吗呢吧啊么" || best.word.first() !in "我你他她您大今明昨这那有可想要能") continue
            val joined = best.copy(word = if (suffix) best.word + part else part + best.word,
                target = if (suffix) best.target + key else key + best.target,
                substitutions = best.substitutions.map { it + start * 128 })
            if (direct.firstOrNull()?.let { it.strong && it.edits <= best.edits } == true) return direct
            return (listOf(joined) + direct).distinctBy { it.word }.take(3)
        }
        return direct
    }

    private fun search(code: String, nine: Boolean, weights: (Int, Char) -> Int,
                       previous: String?, policy: CorrectionPolicy, checkActive: () -> Unit): List<AdaptiveCorrection.Hit> {
        val limit = budget(code.length)
        val queryBits = mask(code, false)
        val scratch = Distance(code, limit)
        val candidates = HashMap<String, AdaptiveCorrection.Hit>()
        val exact = HashSet<String>()
        var scanned = 0
        val initials = !nine && code.count { it in "aeiouv" } <= 1
        for (length in code.length-limit..minOf(64, code.length+limit)) {
            for (row in byLength[length]) {
                if (++scanned and 511 == 0) checkActive()
                if (row.kind == 1 && !nine && !initials) continue
                // A single transposition can destroy at most three distinct bigrams.
                val bits = if (nine) row.digits else row.letters
                if (java.lang.Long.bitCount(bits and queryBits.inv()) > limit * 3 ||
                    java.lang.Long.bitCount(queryBits and bits.inv()) > limit * 3) continue
                val edits = scratch.edits(row.code, nine, keyDigits)
                if (edits == 0) {
                    exact.add(row.word)
                    continue
                }
                if (edits > limit || edits > budget(length) || length < 4 && edits > 1) continue
                if (row.kind != 0 && (code.length < 4 || nine && length < 6 ||
                        row.kind == 1 && length < 6 && length != code.length)) continue
                val target = if (nine) NineKeyCandidateRules.encodeDigits(row.code) else row.code
                if (edits == 1 && policy.blockedPair(code,target)) continue
                val changes = scratch.substitutions(target)
                if ((!policy.near && changes.isNotEmpty()) ||
                    (!policy.spelling && edits > changes.size)) continue
                var support = 0
                for (pair in changes) {
                    val index = pair / 128
                    val wanted = (pair % 128).toChar()
                    val close = if (nine) {
                        val gap = abs(code[index] - wanted)
                        gap == 3 || gap == 1 && (code[index] - '1') / 3 == (wanted - '1') / 3
                    } else org.fcitx.fcitx5.android.data.correction.NeighborCorrection.adjacent(code[index], wanted)
                    if (!close && !policy.spelling) { support = Int.MIN_VALUE; break }
                    support += (if (close) 7 else -4) + weights(index, wanted).coerceIn(0, 30)
                }
                if (support == Int.MIN_VALUE) continue
                val contextual = !previous.isNullOrBlank() &&
                    ReadingContext.preferred(listOf(row.word), previous) == row.word
                val score = 100 - edits * 25 + support.coerceIn(-12, 24) +
                    (if (changes.isEmpty()) 10 else 0) + (if (contextual) 22 else 0) +
                    minOf(10, (32 - Integer.numberOfLeadingZeros(row.frequency.coerceAtLeast(0)))) +
                    when (row.kind) { 1 -> if (initials) 0 else -18; 2 -> -8; else -> 0 }
                val old = candidates[row.word]
                if (old == null || old.score < score)
                    candidates[row.word] = AdaptiveCorrection.Hit(row.word, target, score, edits,
                        changes, strong = false, abbreviated = row.kind != 0)
            }
        }
        val best = candidates.values.filter {
            it.word !in exact && (it.edits == 1 || code.length >= 8 || it.word.length >= 3) &&
                (!it.abbreviated || initials || it.edits <= 1 || code.length >= 10)
        }.sortedWith(
            compareByDescending<AdaptiveCorrection.Hit> { it.score }.thenBy { it.edits }.thenBy { it.word })
        val leader = best.firstOrNull() ?: return emptyList()
        val margin = leader.score - (best.getOrNull(1)?.score ?: -100)
        val clear = exact.isEmpty() && margin >= (if (nine || leader.abbreviated) 10 else 5) &&
            code.length >= (if (nine) 7 else 5) && code.length >= leader.edits * 4 &&
            (!leader.abbreviated || code.length >= 6) && leader.score >= 100 - leader.edits * 25 -
                (if (code.length >= 12 && leader.word.length >= 4 && margin >= 16) 12 else 0)
        return best.take(3).filter { it.score >= leader.score - 12 }.mapIndexed { i, hit ->
            if (i == 0 && clear) hit.copy(strong = true) else hit
        }
    }

    companion object {
        private val frames = listOf("ma" to "吗", "ne" to "呢", "ba" to "吧",
            "ya" to "呀", "a" to "啊", "le" to "了",
            "bangwo" to "帮我", "qingbangwo" to "请帮我", "nengbuneng" to "能不能",
            "qingwen" to "请问", "nizhidao" to "你知道", "woxiangzhidao" to "我想知道")
        fun budget(size: Int) = when (size) {
            in 0..2 -> 0
            in 3..5 -> 1
            in 6..10 -> 2
            in 11..35 -> 3
            else -> 4
        }
    }
}
