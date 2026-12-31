// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.lm.LmScores

import kotlin.math.abs

/** Index of dictionary readings. Never stores a query or an editor context. */
internal class CorrectionSearch @JvmOverloads constructor(
    rows: Sequence<String>,
    private val languageModel: () -> LmScores? = { null }
) {
    private data class Form(val word: String, val code: String, val kind: Int, val frequency: Int,
                            val letters: Long, val digits: Long)
    private val byLength = Array(65) { ArrayList<Form>() }
    // Available before the optional UI syllable index is warm. Keep the actual
    // dictionary syllables, not all substrings of concatenated readings.
    private val syllableKeys = HashSet<String>()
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

    // The compact vocabulary contains both names and administrative forms. Retain only
    // confirmed pairs. A hit here is a backup, never an instruction to replace literal text.
    private val cities: List<Form>
    private val destinations: Set<String>
    private val interiorCities: Map<String, Form?>
    private val literalQuestions: Set<String>

    init {
        val municipal = HashMap<String, String>()
        val journeys = HashSet<Pair<String, String>>()
        for (row in rows) {
            val fields = row.split('\t')
            val word = fields[0]
            val syllables = fields.getOrNull(1)?.split('\'', ' ') ?: continue
            if (word.length < 2 || word.length != syllables.size ||
                syllables.any { it.isEmpty() || it.any { c -> c !in 'a'..'z' } }) continue
            syllableKeys.addAll(syllables)
            val freq = fields.getOrNull(4)?.toIntOrNull() ?: 0
            val verifiedInitial = fields.getOrNull(2)?.contains("常用词简拼") == true
            fun add(code: String, kind: Int) {
                if (code.length in 3..64)
                    byLength[code.length].add(Form(word, code, kind,
                        if (kind == 1 && verifiedInitial) freq * 4 else freq, mask(code, false), mask(code, true)))
            }
            val full = syllables.joinToString("")
            if (word.length in 3..7 && word.endsWith("市") && syllables.last() == "shi") {
                municipal[word.dropLast(1)] = full.dropLast(3)
            }
            // An independent phrase must attest both the destination and its pronunciation.
            val cue = word.indexOfLast { it == '去' || it == '到' || it == '在' }
            if (cue >= 0 && word.length - cue in 3..7 && syllables[cue] == when (word[cue]) {
                    '去' -> "qu"
                    '到' -> "dao"
                    else -> "zai"
                }) {
                journeys.add(word.substring(cue + 1) to syllables.subList(cue + 1, syllables.size).joinToString(""))
            }
            add(full, 0)
            if (word.length >= 3) {
                val initials = buildString { syllables.forEach { append(it.first()) } }
                add(initials, 1)
                if (word.length == 3) continue
                if (syllables.first().length > 1) add(syllables.first() + initials.drop(1), 2)
                if (syllables.last().length > 1) add(initials.dropLast(1) + syllables.last(), 2)
            }
        }
        cities = byLength.asSequence().flatten().filter {
            it.kind == 0 && municipal[it.word] == it.code
        }.distinctBy { it.word }.toList()
        // This tiny index is built alongside the lexicon, never on the typing thread.
        // An ambiguous deletion stays ambiguous, even if a third matching city follows it.
        interiorCities = buildMap {
            for (city in cities) for (i in 1 until city.code.length - 2) {
                val key = city.code.removeRange(i, i + 2)
                if (key.length < 4 || missingPair(key, city.code) !in 1 until key.length) continue
                if (!containsKey(key)) put(key, city)
                else if (get(key) != city) put(key, null)
            }
            for (city in cities) remove(city.code)
        }
        literalQuestions = byLength.asSequence().flatten()
            .filter { it.kind != 2 && it.code.length in 11..30 && it.code.endsWith("ma") }
            .mapTo(HashSet()) { it.code }
        destinations = cities.filter { (it.word to it.code) in journeys }.mapTo(HashSet()) { it.word }
    }

    internal fun immediateLocation(code: String, policy: CorrectionPolicy): AdaptiveCorrection.Hit? {
        if (!policy.spelling || code in literalQuestions) return null
        return locationBackup(code, leading = false)
    }

    private fun locationBackup(code: String, leading: Boolean): AdaptiveCorrection.Hit? {
        if (code.length !in 11..30 || !code.endsWith("ma")) return null
        val (start, subject) = CommonReadings.questionStart(code) ?: return null
        val body = code.substring(start.length, code.length - 2)
        if (body.length < 4 || leading && cities.any { it.code == body }) return null
        val city = if (leading) {
            // With no left anchor in the city itself, protect literal words and initials.
            // Count all competing alignments before checking independent travel evidence.
            if (body.length < 5 || byLength[body.length].any { it.kind != 2 && it.code == body }) return null
            cities.singleOrNull { missingPair(body, it.code) >= 0 }?.takeIf {
                it.word in destinations && missingPair(body, it.code) == 0
            }
        } else {
            interiorCities[body]
        } ?: return null
        return AdaptiveCorrection.Hit(subject + city.word + "吗", start + city.code + "ma",
            0, 2, emptyList(), strong = false, abbreviated = false, contextBackup = true,
            missingCityOnset = leading)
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
        if (!policy.active) return emptyList()
        val evidence = if (!nine && !previous.isNullOrBlank())
            CorrectionEvidence(previous, languageModel()) else null
        var literal = false
        if (!nine) {
            for ((i, row) in byLength[code.length].withIndex()) {
                if (i and 511 == 0) checkActive()
                if (row.kind == 2 || row.code != code) continue
                // Protect every homophone, not just the first dictionary row for this code.
                if (evidence == null || evidence.tail.length < 2 || evidence.supportsLiteral(row.word))
                    return emptyList()
                literal = true
            }
        }
        if (!nine && !literal && policy.spelling) {
            locationBackup(code, leading = false)?.let { return listOf(it) }
        }
        val direct = search(code, nine, weights, previous, policy, checkActive, evidence, literal)
        if (literal) return direct
        // A question particle or introductory clause is useful context, not
        // three typos at the end of an otherwise complete sentence. Keep the
        // boundary literal and align only the independently attested clause.
        if (code.length < 12 || direct.any { it.strong && it.edits == 1 }) return direct
        val limit = budget(code.length)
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
        // Missing the start of a place name is weaker than any existing correction.
        if (direct.isEmpty() && !nine && policy.spelling) {
            locationBackup(code, leading = true)?.let { return listOf(it) }
        }
        return direct
    }

    /** A high edit distance is insufficient evidence to discard a complete
     * phonetic reading just because the phrase is outside the short dictionary. */
    private fun fullySpelled(code: String): Boolean {
        val reachable = BooleanArray(code.length + 1)
        reachable[0] = true
        for (i in code.indices) {
            if (!reachable[i]) continue
            for (end in i + 1..minOf(i + 6, code.length)) {
                if (!reachable[end] && code.substring(i, end) in syllableKeys) {
                    if (end == code.length) return true
                    reachable[end] = true
                }
            }
        }
        return false
    }

    private fun search(code: String, nine: Boolean, weights: (Int, Char) -> Int,
                       previous: String?, policy: CorrectionPolicy, checkActive: () -> Unit,
                       evidence: CorrectionEvidence? = null, literal: Boolean = false): List<AdaptiveCorrection.Hit> {
        val limit = if (literal) 1 else budget(code.length)
        val allowGap = !nine && policy.spelling
        val maxExtra = if (allowGap) maxOf(2, limit) else limit
        val tail = evidence?.tail ?: previous?.let(ReadingContext::tail)
        val queryBits = mask(code, false)
        val scratch = Distance(code, limit)
        var validReading: Boolean? = null
        val candidates = HashMap<String, AdaptiveCorrection.Hit>()
        val exact = HashSet<String>()
        var scanned = 0
        var singleOmission = false
        val initials = !nine && code.count { it in "aeiouv" } <= 1
        for (length in code.length-limit..minOf(64, code.length+maxExtra)) {
            for (row in byLength[length]) {
                if (++scanned and 511 == 0) checkActive()
                // Three initials have many neighbours. Only match them against another
                // exact code, with a corroborating phrase, never as general fuzzy hits.
                if (row.kind == 1 && length == 3 && !literal) continue
                if (row.kind == 1 && !nine && !initials) continue
                if (literal && row.kind == 2) continue
                // One contiguous gap can be checked with two linear comparisons. Never relax
                // the edit budget for two substitutions, two separated gaps or short initials.
                val gap = if (allowGap && row.kind == 0 && length == code.length + 2)
                    missingPair(code, row.code) else -1
                if (gap < 0 && length > code.length + limit) continue
                // A single transposition can destroy at most three distinct bigrams.
                val bits = if (nine) row.digits else row.letters
                if (java.lang.Long.bitCount(bits and queryBits.inv()) > limit * 3 ||
                    java.lang.Long.bitCount(queryBits and bits.inv()) > limit * 3) continue
                val edits = if (gap >= 0) 2 else scratch.edits(row.code, nine, keyDigits)
                if (edits == 0) {
                    exact.add(row.word)
                    continue
                }
                if (gap < 0 && (edits > limit || edits > budget(length) || length < 4 && edits > 1)) continue
                if (row.kind != 0 && (code.length < 4 && !literal || nine && length < 6 ||
                        row.kind == 1 && length < 6 && length != code.length)) continue
                val target = if (nine) NineKeyCandidateRules.encodeDigits(row.code) else row.code
                if (edits == 1 && policy.blockedPair(code,target)) continue
                val changes = if (gap >= 0) emptyList() else scratch.substitutions(target)
                if ((!policy.near && changes.isNotEmpty()) ||
                    (!policy.spelling && edits > changes.size)) continue
                var support = 0
                var corroborated = false
                for (pair in changes) {
                    val index = pair / 128
                    val wanted = (pair % 128).toChar()
                    val close = if (nine) {
                        val gap = abs(code[index] - wanted)
                        gap == 3 || gap == 1 && (code[index] - '1') / 3 == (wanted - '1') / 3
                    } else org.fcitx.fcitx5.android.data.correction.NeighborCorrection.adjacent(code[index], wanted)
                    if (!close && !policy.spelling) { support = Int.MIN_VALUE; break }
                    val evidence = weights(index, wanted).coerceIn(0, 30)
                    if (evidence >= 8) corroborated = true
                    support += (if (close) 7 else -4) + evidence
                }
                if (support == Int.MIN_VALUE) continue
                val strength = if (literal || gap >= 0) evidence?.backupStrength(row.word) ?: 0 else 0
                if (literal && strength == 0) continue
                val contextual = strength > 0 || (!tail.isNullOrEmpty() &&
                    ReadingContext.cueLength(row.word, tail) > 0)
                // Length buckets are ascending. A matching single omission has already
                // been seen before we score any adjacent pair of missing letters.
                if (row.kind == 0 && edits == 1 && length == code.length + 1) singleOmission = true
                val interiorGap = gap > 0 && gap < code.length
                if (gap >= 0 && !interiorGap && !contextual && code.length < 6) continue
                // Two edits in a short run often replace an unrelated syllable. Require
                // touch, learned or contextual support before offering such a rewrite.
                if (!nine && changes.isNotEmpty() && edits > 1 && code.length < 4 * edits &&
                    !contextual && !corroborated) continue
                // A substitution plus one more edit can replace an entire syllable.
                // Preserve omission and transposition paths as well as genuine
                // context/touch evidence. A lone fuzzy hit is not such evidence.
                val distant = edits >= 3 || (edits == 2 && changes.isNotEmpty())
                if (!nine && distant && !contextual && !corroborated) {
                    val spelled = validReading ?: fullySpelled(code).also { validReading = it }
                    if (spelled) continue
                }
                val spellingBonus = when {
                    // Do not let a speculative substitution tie a transposition or an
                    // omission merely because the other word has a high global count.
                    changes.isNotEmpty() -> if (!nine && !corroborated && edits == 1) -2 else 0
                    interiorGap -> if (singleOmission) 26 else 31
                    gap >= 0 -> 12
                    nine || row.kind != 0 || edits != 1 -> 10
                    // A new syllable onset is not evidence of an accidental trailing key.
                    unfinishedOnset(code, target) -> 0
                    else -> 10
                }
                // Several different words can all fit the same context. Neither their
                // frequency nor a small model-score difference resolves that ambiguity.
                val score = if (literal) strength * 10 - edits else
                    100 - edits * 25 + support.coerceIn(-12, 24) +
                    spellingBonus + (if (contextual) 22 else 0) +
                    minOf(10, (32 - Integer.numberOfLeadingZeros(row.frequency.coerceAtLeast(0)))) +
                    when (row.kind) { 1 -> if (initials) 0 else -18; 2 -> -8; else -> 0 }
                val old = candidates[row.word]
                if (old == null || old.score < score)
                    candidates[row.word] = AdaptiveCorrection.Hit(row.word, target, score, edits,
                        changes, strong = false, abbreviated = row.kind != 0, contextBackup = literal)
            }
        }
        val best = candidates.values.filter {
            it.word !in exact && (it.edits == 1 || code.length >= 8 || it.word.length >= 3 ||
                (!nine && !it.abbreviated && it.edits == 2 && missingPair(code, it.target) >= 0)) &&
                (!it.abbreviated || initials || it.edits <= 1 || code.length >= 10)
        }.sortedWith(
            compareByDescending<AdaptiveCorrection.Hit> { it.score }.thenBy { it.edits }
                // Keep every typed key on a tie: xiaznai can recover xianzai
                // by swapping adjacent keys, or xiazai by dropping one.
                .thenBy { !nine && it.target.length < code.length }.thenBy { it.word })
        val leader = best.firstOrNull() ?: return emptyList()
        if (literal) return if (best.size == 1) listOf(leader) else emptyList()
        val margin = leader.score - (best.getOrNull(1)?.score ?: -100)
        // A distant replacement can be the sole hit, but that alone is not
        // evidence of intent. Keep it selectable without displacing the leader.
        val speculative = !nine && leader.edits == 1 && (unfinishedOnset(code, leader.target) ||
            (leader.substitutions.isNotEmpty() && leader.score < 80))
        // The same two letters can complete different words at different offsets. Do
        // not let the interior bonus alone suppress the competing edge alignment.
        val alternative = if (!nine && leader.edits == 2 && !leader.abbreviated)
            best.take(3).drop(1).firstOrNull {
                it.edits == 2 && !it.abbreviated && movedGap(code, leader.target, it.target)
            } else null
        val wholeSyllable = !nine && !leader.abbreviated && leader.edits == 2 &&
            changesWholeSyllable(code, leader.target)
        val clear = !speculative && !wholeSyllable && alternative == null && exact.isEmpty() && margin >= (if (nine || leader.abbreviated) 10 else 5) &&
            code.length >= (if (nine) 7 else 5) && code.length >= leader.edits * 4 &&
            (!leader.abbreviated || code.length >= 6) && leader.score >= 100 - leader.edits * 25 -
                (if (code.length >= 12 && leader.word.length >= 4 && margin >= 16) 12 else 0)
        return best.take(3).filter { it.score >= leader.score - 12 || it === alternative }.mapIndexed { i, hit ->
            if (i == 0 && clear) hit.copy(strong = true) else hit
        }
    }

    // A pair of letters can be a complete syllable, e.g. inserting or deleting
    // "bu" reverses the meaning. Keep this option, but never predict it ahead
    // of the literal reading, including on the pending page. Repeated letters
    // can shift the greedy alignment, so inspect all valid gap positions.
    private fun changesWholeSyllable(code: String, target: String): Boolean {
        if (abs(code.length - target.length) != 2) return false
        val short = if (code.length < target.length) code else target
        val full = if (code.length < target.length) target else code
        var start = short.length
        while (start > 0 && short[start - 1] == full[start + 1]) start--
        for (i in 0..short.length) {
            if (i >= start && full.substring(i, i + 2) in syllableKeys &&
                (i == 0 || fullySpelled(short.substring(0, i))) &&
                (i == short.length || fullySpelled(short.substring(i)))) return true
            if (i < short.length && short[i] != full[i]) break
        }
        return false
    }

    private fun unfinishedOnset(code: String, target: String) =
        code.length == target.length + 1 && code.last() !in "aeiouv" &&
            code.last() != target.last() && code.startsWith(target)

    companion object {
        fun movedGap(code: String, first: String, other: String): Boolean {
            val a = missingPair(code, first)
            if (a < 0) return false
            val b = missingPair(code, other)
            return b >= 0 && a != b && first.regionMatches(a, other, b, 2)
        }

        // Return the insertion point. Prefer an interior alignment when repeated letters
        // allow a gap either in the middle or at the end of the spelling.
        fun missingPair(code: String, full: String): Int {
            if (full.length != code.length + 2) return -1
            var i = 0
            while (i < code.length && code[i] == full[i]) i++
            if (i == code.length && i > 1 && code[i - 1] == full[i + 1]) i--
            return if (code.regionMatches(i, full, i + 2, code.length - i)) i else -1
        }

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
