/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.prefs.VoiceQualityPreferences
import org.fcitx.fcitx5.android.data.lm.BigramModel
import org.fcitx.fcitx5.android.data.lm.BigramScorer
import org.fcitx.fcitx5.android.data.lm.ConfusionSets

import android.content.Context
import kotlin.concurrent.thread

/**
 * Homophone correction for dictation: the recognizer usually gets the phonetics right and the
 * characters wrong. Given a Chinese sentence we match contiguous spans against a syllable index
 * built from the shipped vocabulary files, and only rewrite a span when
 *
 * - the replacement has exactly the same syllables (a true homophone),
 * - the replacement is a vocabulary word that is strictly more likely than the original span,
 * - the replacement weight clears [MIN_APPLY_WEIGHT] (personal/daily vocabulary, not song titles),
 * - a small per-utterance budget of changed characters is respected.
 *
 * When a [BigramScorer] is available the class additionally runs a lattice Viterbi pass: every
 * position may stay as the original text or become a same-length homophone word, and the path is
 * scored with `w1 * unigram(word) + w2 * bigram(previous, word)`. The rewrite is only applied when
 * it beats the best "no rewrite" path by [MIN_BIGRAM_GAIN]. Setting [w2] to zero (or leaving the
 * scorer null) keeps the original greedy behaviour, which is the compatibility contract for the
 * user visible setting.
 *
 * The class is deliberately Android-free except for [VoiceHomophoneAssets]; JVM tests construct it
 * with small hand-written tables.
 */
internal class PinyinHomophoneCorrector(
    private val charSyllables: Map<Char, List<String>>,
    private val entriesByKey: Map<String, List<Entry>>,
    private val bigram: BigramScorer? = null,
    private val w1: Double = 1.0,
    private val w2: Double = 1.2,
    confusions: ConfusionSets? = null,
) {
    data class Entry(val word: String, val weight: Double)

    /**
     * Filled by [VoiceHomophoneAssets] from a background preload; the first utterance may therefore
     * run without the confusion tables while later ones use them.
     */
    @Volatile
    private var confusionSets: ConfusionSets? = confusions

    internal fun attachConfusions(sets: ConfusionSets) {
        if (confusionSets == null) confusionSets = sets
    }

    private val entryWeight: Map<String, Double> = buildMap {
        for ((_, list) in entriesByKey) for (entry in list) {
            val current = get(entry.word)
            if (current == null || entry.weight > current) put(entry.word, entry.weight)
        }
    }

    /** Reverse index used to expand fuzzy-pinyin candidates (z/zh, n/l, nasal finals...). */
    private val charsBySyllable: Map<String, List<Char>> = buildMap<String, MutableList<Char>> {
        for ((char, syllables) in charSyllables) {
            for (syllable in syllables) {
                if (syllable.isEmpty()) continue
                getOrPut(syllable) { mutableListOf<Char>() }.add(char)
            }
        }
    }

    fun correct(input: String): String {
        if (input.length < MIN_TEXT_LENGTH) return input
        if (input.any { it.isLetterOrDigit() && it !in HAN_RANGE }) return input
        if (input.none { it in HAN_RANGE }) return input
        if (bigram == null || w2 <= 0.0) return correctGreedy(input)
        return runCatching { correctWithBigram(input) }.getOrElse { correctGreedy(input) }
    }

    private fun correctGreedy(input: String): String {
        val chars = StringBuilder(input)
        // Budget counts characters, not words: one 2-char word must fit in a short sentence.
        var budget = changedCharBudget(input)
        var i = 0
        while (i < chars.length) {
            if (chars[i] !in HAN_RANGE) {
                i++
                continue
            }
            var bestWord: String? = null
            var bestLength = 0
            var bestGain = 0.0
            val key = StringBuilder()
            var length = 0
            while (length < MAX_SPAN && i + length < chars.length) {
                val char = chars[i + length]
                if (char !in HAN_RANGE) break
                val syllables = charSyllables[char] ?: break
                if (syllables.size != 1) break
                if (length > 0) key.append('\'')
                key.append(syllables[0])
                length++
                if (length < MIN_SPAN) continue
                val original = (0 until length).map { chars[i + it] }.joinToString("")
                val originalWeight = entryWeight[original] ?: 0.0
                val candidates = entriesByKey[key.toString()] ?: continue
                for (entry in candidates) {
                    if (entry.word.length != length || entry.word == original) continue
                    if (entry.weight < MIN_APPLY_WEIGHT) continue
                    if (entry.weight <= originalWeight) continue
                    val gain = entry.weight - originalWeight
                    if (gain > bestGain) {
                        bestGain = gain
                        bestWord = entry.word
                        bestLength = length
                    }
                }
            }
            if (bestWord != null && bestLength > 0 && bestLength <= budget) {
                chars.replace(i, i + bestLength, bestWord)
                budget -= bestLength
                i += bestLength
            } else {
                i++
            }
        }
        return chars.toString()
    }

    private class Node(
        val start: Int,
        val end: Int,
        val word: String,
        val id: Int,
        val original: Boolean,
        val confusion: Boolean = false,
        val similarity: Double = 0.0,
    )

    private fun wordScore(node: Node): Double =
        if (node.confusion) W_SIM * node.similarity
        else (entryWeight[node.word] ?: 0.0) * w1

    private fun correctWithBigram(input: String): String {
        val scorer = bigram ?: return correctGreedy(input)
        val output = StringBuilder(input.length)
        var budget = changedCharBudget(input)
        // Confusion-driven rewrites are much more risky than vocabulary words; cap them per sentence.
        val confusionBudget = intArrayOf(MAX_CONFUSION_CHANGED_CHARS)
        var i = 0
        while (i < input.length) {
            if (input[i] !in HAN_RANGE) {
                output.append(input[i])
                i++
                continue
            }
            var end = i
            while (end < input.length &&
                input[end] in HAN_RANGE &&
                charSyllables[input[end]]?.size == 1
            ) {
                end++
            }
            if (end == i) {
                output.append(input[i])
                i++
                continue
            }
            val run = input.substring(i, end)
            val corrected = correctRun(run, scorer, budget, confusionBudget)
            output.append(corrected.first)
            budget -= corrected.second
            i = end
        }
        return output.toString()
    }

    /** Returns the rewritten run and how many characters it changed. */
    private fun correctRun(
        run: String,
        scorer: BigramScorer,
        budget: Int,
        confusionBudget: IntArray,
    ): Pair<String, Int> {
        val n = run.length
        if (n < MIN_SPAN || budget < 2) return run to 0
        val syllables = run.map { charSyllables.getValue(it).single() }

        val nodes = ArrayList<Node>(n * 4)
        val byEnd = Array(n + 1) { ArrayList<Int>(4) }
        for (start in 0 until n) {
            val maxLength = minOf(MAX_SPAN, n - start)
            val key = StringBuilder()
            for (length in 1..maxLength) {
                if (length > 1) key.append('\'')
                key.append(syllables[start + length - 1])
                val original = run.substring(start, start + length)
                nodes.add(Node(start, start + length, original, scorer.id(original), true))
                if (length == 1) {
                    addConfusionCandidates(start, run[start], syllables[start], nodes, scorer)
                }
                if (length >= MIN_SPAN) {
                    val candidates = entriesByKey[key.toString()]
                    if (candidates != null) {
                        for (entry in candidates) {
                            if (entry.word.length != length || entry.word == original) continue
                            nodes.add(
                                Node(start, start + length, entry.word, scorer.id(entry.word), false)
                            )
                        }
                    }
                }
            }
        }
        for (index in nodes.indices) byEnd[nodes[index].end].add(index)

        val best = DoubleArray(nodes.size) { Double.NEGATIVE_INFINITY }
        val back = IntArray(nodes.size) { -1 }
        for (end in 1..n) {
            for (nodeIndex in byEnd[end]) {
                val node = nodes[nodeIndex]
                val nodeScore = wordScore(node)
                if (node.start == 0) {
                    best[nodeIndex] = nodeScore
                    continue
                }
                var bestScore = Double.NEGATIVE_INFINITY
                var bestPrev = -1
                for (prevIndex in byEnd[node.start]) {
                    if (best[prevIndex] == Double.NEGATIVE_INFINITY) continue
                    val prev = nodes[prevIndex]
                    val score = best[prevIndex] + nodeScore +
                        scorer.normalizedBigram(prev.id, node.id) * w2 / BIGRAM_SCALE
                    if (score > bestScore) {
                        bestScore = score
                        bestPrev = prevIndex
                    }
                }
                best[nodeIndex] = bestScore
                back[nodeIndex] = bestPrev
            }
        }

        var bestLast = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (nodeIndex in byEnd[n]) {
            if (best[nodeIndex] > bestScore) {
                bestScore = best[nodeIndex]
                bestLast = nodeIndex
            }
        }
        if (bestLast < 0) return run to 0

        // Best path that never changes a character.
        var baselineScore = Double.NEGATIVE_INFINITY
        run {
            val baseline = DoubleArray(nodes.size) { Double.NEGATIVE_INFINITY }
            for (end in 1..n) {
                for (nodeIndex in byEnd[end]) {
                    val node = nodes[nodeIndex]
                    if (!node.original) continue
                    val nodeScore = wordScore(node)
                    if (node.start == 0) {
                        baseline[nodeIndex] = nodeScore
                        continue
                    }
                    var score = Double.NEGATIVE_INFINITY
                    for (prevIndex in byEnd[node.start]) {
                        if (!nodes[prevIndex].original) continue
                        if (baseline[prevIndex] == Double.NEGATIVE_INFINITY) continue
                        score = maxOf(
                            score,
                            baseline[prevIndex] + nodeScore +
                                scorer.normalizedBigram(nodes[prevIndex].id, node.id) * w2 / BIGRAM_SCALE
                        )
                    }
                    baseline[nodeIndex] = score
                }
            }
            for (nodeIndex in byEnd[n]) {
                if (!nodes[nodeIndex].original) continue
                baselineScore = maxOf(baselineScore, baseline[nodeIndex])
            }
        }
        if (bestScore - baselineScore < MIN_BIGRAM_GAIN) return run to 0

        val path = ArrayList<Node>(n)
        var cursor = bestLast
        while (cursor >= 0) {
            path.add(nodes[cursor])
            cursor = back[cursor]
        }
        path.reverse()

        var changed = 0
        var confusionChanged = 0
        var applied = false
        val builder = StringBuilder(n)
        for (node in path) {
            val originalSpan = run.substring(node.start, node.start + node.word.length)
            if (!node.original && node.word != originalSpan) {
                if (node.confusion) {
                    // Single-character confusion candidates have no vocabulary weight.
                    confusionChanged += node.word.length
                } else {
                    if (node.word.length < MIN_SPAN) return run to 0
                    if ((entryWeight[node.word] ?: 0.0) < MIN_APPLY_WEIGHT) return run to 0
                }
                changed += node.word.length
                applied = true
            }
            builder.append(node.word)
        }
        if (!applied || changed > budget) return run to 0
        if (confusionChanged > confusionBudget[0]) return run to 0
        if (confusionChanged > 0 && bestScore - baselineScore < MIN_BIGRAM_GAIN_SIM) return run to 0
        confusionBudget[0] -= confusionChanged
        val result = builder.toString()
        val realChanged = result.indices.count { result[it] != run[it] }
        return if (realChanged == 0) run to 0 else result to realChanged
    }

    /**
     * Adds single-character homophone / look-alike candidates for the character at [start].
     *
     * Stroke candidates need the same base syllable (the confusion table only groups glyphs) and
     * are blocked for the first four characters of a run, where proper names are common. Homophone
     * candidates are always allowed because they cannot change the pronunciation.
     */
    private fun addConfusionCandidates(
        start: Int,
        source: Char,
        sourceSyllable: String,
        nodes: MutableList<Node>,
        scorer: BigramScorer,
    ) {
        val sets = confusionSets ?: return
        val homophones = sets.samePinyin(source)
        for (candidate in homophones) {
            if (candidate == source) continue
            nodes.add(
                Node(
                    start,
                    start + 1,
                    candidate.toString(),
                    scorer.id(candidate.toString()),
                    false,
                    confusion = true,
                    similarity = SIM_PINYIN,
                )
            )
        }
        // Fuzzy-pinyin neighbours (z/zh, c/ch, s/sh, l/n, in/ing, en/eng, an/ang, ian/iang,
        // uan/uang) cover recognition slips the exact homophone table cannot reach.
        val seen = homophones.toHashSet()
        for (candidate in fuzzyCandidates(source, sourceSyllable)) {
            if (candidate == source || !seen.add(candidate)) continue
            nodes.add(
                Node(
                    start,
                    start + 1,
                    candidate.toString(),
                    scorer.id(candidate.toString()),
                    false,
                    confusion = true,
                    similarity = SIM_FUZZY,
                )
            )
        }
        if (start < PROPER_NAME_PREFIX_LENGTH) return
        for (candidate in sets.sameStroke(source)) {
            if (candidate == source) continue
            if (homophones.indexOf(candidate) >= 0) continue
            if (charSyllables[candidate]?.singleOrNull() != sourceSyllable) continue
            nodes.add(
                Node(
                    start,
                    start + 1,
                    candidate.toString(),
                    scorer.id(candidate.toString()),
                    false,
                    confusion = true,
                    similarity = SIM_STROKE,
                )
            )
        }
    }

    private fun fuzzyCandidates(source: Char, syllable: String): List<Char> {
        if (syllable.isEmpty()) return emptyList()
        val result = LinkedHashSet<Char>()
        for (variant in fuzzySyllables(syllable)) {
            val chars = charsBySyllable[variant] ?: continue
            for (char in chars) {
                result.add(char)
                if (result.size >= MAX_FUZZY_CANDIDATES) break
            }
            if (result.size >= MAX_FUZZY_CANDIDATES) break
        }
        result.remove(source)
        return result.toList()
    }

    /** Fuzzy-pinyin spellings of [syllable]: z/zh, c/ch, s/sh, l/n plus the nasal finals. */
    private fun fuzzySyllables(syllable: String): List<String> {
        val initial = INITIALS.firstOrNull {
            syllable.startsWith(it) && syllable.length > it.length
        } ?: ""
        val final = syllable.substring(initial.length)
        val initials = when (initial) {
            "zh" -> listOf("zh", "z")
            "ch" -> listOf("ch", "c")
            "sh" -> listOf("sh", "s")
            "z" -> listOf("z", "zh")
            "c" -> listOf("c", "ch")
            "s" -> listOf("s", "sh")
            "l" -> listOf("l", "n")
            "n" -> listOf("n", "l")
            else -> listOf(initial)
        }
        val finals = FINAL_VARIANTS[final] ?: listOf(final)
        val out = ArrayList<String>(initials.size * finals.size)
        for (i in initials) for (f in finals) {
            val candidate = i + f
            if (candidate != syllable && candidate !in out) out.add(candidate)
        }
        return out
    }

    private fun changedCharBudget(input: String): Int =
        minOf(MAX_CHANGED_CHARS, maxOf(2, input.count { it in HAN_RANGE } / 8))

    companion object {
        private val HAN_RANGE = '\u4e00'..'\u9fff'
        private const val MIN_TEXT_LENGTH = 4
        private const val MAX_SPAN = 6
        private const val MIN_SPAN = 2
        private const val MAX_CHANGED_CHARS = 6
        private const val MIN_APPLY_WEIGHT = 2.0
        private const val MIN_BIGRAM_GAIN = 0.5
        private const val BIGRAM_SCALE = 10.0

        /** Word score of a confusion candidate before the bigram term. */
        private const val W_SIM = 0.3
        private const val SIM_PINYIN = 1.0
        private const val SIM_STROKE = 0.5

        /** Confusion rewrites need a much clearer context win than vocabulary words. */
        private const val MIN_BIGRAM_GAIN_SIM = 1.5
        private const val MAX_CONFUSION_CHANGED_CHARS = 2
        private const val PROPER_NAME_PREFIX_LENGTH = 4

        /** Fuzzy pinyin neighbours; long initials must come first for prefix matching. */
        private val INITIALS = listOf("zh", "ch", "sh", "z", "c", "s", "l", "n")
        private val FINAL_VARIANTS = mapOf(
            "an" to listOf("an", "ang"), "ang" to listOf("ang", "an"),
            "ian" to listOf("ian", "iang"), "iang" to listOf("iang", "ian"),
            "uan" to listOf("uan", "uang"), "uang" to listOf("uang", "uan"),
            "en" to listOf("en", "eng"), "eng" to listOf("eng", "en"),
            "in" to listOf("in", "ing"), "ing" to listOf("ing", "in"),
        )
        private const val SIM_FUZZY = 0.9
        private const val MAX_FUZZY_CANDIDATES = 12
    }
}

/** User facing knobs for the bigram pass; stored next to the other input tool preferences. */
internal object VoiceCorrectionSettings {
    const val KEY_BIGRAM = "bigram-enabled"

    /** Weights are tuned automatically; there is deliberately no user-facing knob. */
    data class Weights(val w1: Double, val w2: Double)

    fun preferences(context: Context) =
        context.getSharedPreferences(context.packageName + "_preferences", Context.MODE_PRIVATE)
    fun bigramEnabled(context: Context) = preferences(context).getBoolean(KEY_BIGRAM, true)

    /**
     * Context scoring re-ranks the legacy greedy result, so the word-list weight stays at 1.0.
     * Only the bigram weight follows the loaded model: no model means pure legacy behaviour.
     */
    fun autoWeights(modelAvailable: Boolean): Weights =
        if (modelAvailable) Weights(w1 = 1.0, w2 = 1.2) else Weights(w1 = 1.0, w2 = 0.0)
}

/** Lazily builds the shipped correction tables once per process. */
internal object VoiceHomophoneAssets {
    @Volatile
    private var corrector: PinyinHomophoneCorrector? = null
    private var attempted = false
    private var confusionPreloadStarted = false

    fun get(context: Context): PinyinHomophoneCorrector? {
        corrector?.let { return it }
        synchronized(this) {
            corrector?.let { return it }
            if (attempted) return null
            attempted = true
            corrector = runCatching { load(context.applicationContext) }.getOrNull()
            return corrector
        }
    }

    /** Drops the cached tables and the mapped bigram model (settings changed / memory pressure). */
    fun release() {
        synchronized(this) {
            corrector = null
            attempted = false
        }
    }

    private fun load(context: Context): PinyinHomophoneCorrector {
        val syllables = HashMap<Char, List<String>>(16_384)
        context.assets.open("handwriting/pinyin.tsv").bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] !in '\u4e00'..'\u9fff') continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val reading = baseSyllable(line.substring(tab + 1))
                if (reading.isEmpty()) continue
                syllables[line[0]] = listOf(reading)
            }
        }
        val entries = HashMap<String, MutableList<PinyinHomophoneCorrector.Entry>>(16_384)
        readVocabulary(context, entries)
        val bigram = if (VoiceCorrectionSettings.bigramEnabled(context)) {
            BigramModel.open(context)
        } else {
            null
        }
        val weights = VoiceCorrectionSettings.autoWeights(bigram != null)
        val confusions = ConfusionSets.cached()
        val corrector = PinyinHomophoneCorrector(
            syllables,
            entries,
            bigram,
            weights.w1,
            weights.w2,
            confusions,
        )
        if (confusions == null && !confusionPreloadStarted) {
            synchronized(this) {
                if (!confusionPreloadStarted) {
                    confusionPreloadStarted = true
                    // Parsing ~31k lines takes 10–25 ms on a low-end phone; keep it off the caller.
                    thread(name = "voice-confusion-sets", isDaemon = true) {
                        runCatching { ConfusionSets.loadBlocking(context) }
                            .getOrNull()
                            ?.let(corrector::attachConfusions)
                    }
                }
            }
        }
        return corrector
    }

    private fun readVocabulary(
        context: Context,
        out: MutableMap<String, MutableList<PinyinHomophoneCorrector.Entry>>,
    ) {
        context.assets.open("lexicon/readings.tsv").bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val columns = line.split('\t', limit = 5)
                if (columns.size != 5) return@forEach
                // Preserve the strongest original weight once for overlapping sources.
                val baseWeight = when {
                    "personal-vocabulary" in columns[3] -> 3.0
                    "daily-vocabulary" in columns[3] -> 2.5
                    "music-vocabulary" in columns[3] -> 1.2
                    else -> return@forEach
                }
                val word = columns[0].trim()
                if (word.length < 2 || word.any { it !in '\u4e00'..'\u9fff' }) return@forEach
                val key = columns[1].trim().lowercase()
                if (key.isEmpty() || key.split('\'').size != word.length) return@forEach
                val weight = baseWeight + 0.1 * (word.length - 2)
                out.getOrPut(key) { ArrayList(2) }
                    .add(PinyinHomophoneCorrector.Entry(word, weight))
            }
        }
    }

    private fun baseSyllable(reading: String): String {
        val builder = StringBuilder(reading.length)
        val first = reading.trim().split(' ').firstOrNull() ?: return ""
        for (char in first.lowercase()) {
            val plain = when (char) {
                'ā', 'á', 'ǎ', 'à' -> 'a'
                'ē', 'é', 'ě', 'è' -> 'e'
                'ī', 'í', 'ǐ', 'ì' -> 'i'
                'ō', 'ó', 'ǒ', 'ò' -> 'o'
                'ū', 'ú', 'ǔ', 'ù' -> 'u'
                'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> 'v'
                'ń', 'ň', 'ǹ' -> 'n'
                in 'a'..'z' -> char
                else -> continue
            }
            builder.append(plain)
        }
        return builder.toString()
    }
}

/** Shared final-text pipeline for the inline dictation row and the full voice window. */
internal object VoiceFinalText {
    /**
     * Applies hotword normalisation and punctuation to already-recognized text.
     *
     * Chinese uses the optional neural punctuation pack when it is installed and loads correctly;
     * every other language, and every failure path, keeps the deterministic rule punctuator. The
     * caller must treat the return value as final text.
     */
    fun punctuate(context: Context?, language: String, text: String, hotwords: List<String>): String {
        if (text.isBlank()) return ""
        val contextual = if (language == VoiceLanguagePolicy.CHINESE) VoiceContext.correct(text, hotwords) else text
        val normalized = runCatching {
            VoiceHotwordNormalizer.normalize(contextual, hotwords)
        }.getOrDefault(contextual)
        if (context != null && !VoiceQualityPreferences.autoPunctuation(context)) return normalized
        // Explicit spoken punctuation is authoritative even when a neural pack is loaded.
        if (language != "en" && VoiceRulePunctuator.hasSpokenCommands(normalized))
            return VoiceRulePunctuator.finish(language, normalized, hotwords)
        return VoicePunctuation.resolve(
            normalized,
            neural = {
                if (language == VoiceLanguagePolicy.CHINESE && context != null) {
                    VoicePunctuation.punctuate(it)
                } else {
                    null
                }
            },
            rules = {
                runCatching {
                    VoiceRulePunctuator.finish(language, it, hotwords)
                }.getOrDefault(it)
            }
        )
    }

    fun finish(context: Context?, language: String, raw: String, hotwords: List<String>): String {
        if (raw.isBlank()) return ""
        val corrected = if (language == VoiceLanguagePolicy.CHINESE && context != null) {
            runCatching { VoiceHomophoneAssets.get(context)?.correct(raw) }.getOrNull() ?: raw
        } else {
            raw
        }
        return VoiceTextNormalizer.compactChinese(punctuate(context, language, corrected, hotwords))
    }
}
