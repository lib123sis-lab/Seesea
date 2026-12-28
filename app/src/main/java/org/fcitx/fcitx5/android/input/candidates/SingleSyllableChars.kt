/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.lm.WordBigram
import org.fcitx.fcitx5.android.data.lm.WordBigramProvider
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin
import org.fcitx.fcitx5.android.utils.appContext

/**
 * 26 键单音节补字：引擎对 `he` 只给「和/河北/合肥/河南」，缺「河/喝/合/何」。这里维护一张
 * 「无声调音节 -> 单字」索引，输入单个音节时把读音完全一致的单字补到候选条最前面。
 *
 * 主表是 `assets/pinyin/syllable-chars.tsv`，由构建脚本从 `handwriting/pinyin.tsv`（旧字源）、
 * `ninekey/t9-polyphone.tsv`（多音字）和 `usr/share/fcitx5/pinyin/t9-full.txt`（词条对齐拼音）并成，
 * 覆盖 415 个音节、15,710 个单字；资源缺失或解析失败时退回旧的读音表，行为与扩容前一致。
 * 索引只在首次使用时建一次（约 1.6 万条），之后查询是纯内存 hash，排名结果缓存 64 项。
 */
internal object SingleSyllableChars {

    private const val MAX_PER_READING = 8
    private const val TABLE_ASSET = "pinyin/syllable-chars.tsv"
    private val prefixWorker = Dispatchers.IO.limitedParallelism(1)
    // Share the mapped bytes, not the foreground reader's seek position and LRU lock.
    @Volatile private var workerReader: WordBigram? = null

    @Volatile
    private var readings: Map<Char, String>? = null

    @Volatile
    private var index: SyllableCharIndex? = null

    @Volatile
    private var digitCache: Map<String, List<String>>? = null

    /** 语言模型就绪后清掉按「表顺序」缓存的排名，让分数真正参与排序。 */
    @Volatile
    private var rankedWithLanguageModel = false

    /** Concatenated, normalised reading of [text]; null when any character has no reading. */
    fun readingOf(text: String): String? {
        if (text.isEmpty()) return null
        val table = readings ?: runCatching { HandwritingPinyin.readingMap() }.getOrNull().orEmpty()
            .also { readings = it }
        val sb = StringBuilder(text.length * 2)
        for (ch in text) {
            val r = table[ch] ?: return null
            sb.append(RemainderCandidateFilter.normalize(r))
        }
        return sb.toString()
    }

    /** Keep syllable boundaries when checking initials in a table with no reading column. */
    fun primarySyllables(word: String): String? {
        val table = readings ?: return null
        return buildString {
            for (ch in word) {
                val part = syllable(table[ch] ?: return null)
                if (part.isEmpty()) return null
                if (isNotEmpty()) append('\'')
                append(part)
            }
        }
    }

    @Volatile private var frequentInitials: Map<Char, List<String>> = emptyMap()

    fun warm() {
        index()
        val grouped = linkedMapOf<Char, MutableList<String>>()
        for (ch in NineKeyExactReading.EVERYDAY) {
            val text = ch.toString()
            val initial = readingOf(text)?.firstOrNull() ?: continue
            val row = grouped.getOrPut(initial) { ArrayList() }
            if (text !in row) row += text
        }
        frequentInitials = grouped
    }

    fun frequentLetters(letters: String): List<String> {
        val index = frequentInitials
        if (index.isEmpty()) return emptyList()
        return letters.flatMap { index[it].orEmpty().take(6) }
            .sortedBy { NineKeyExactReading.EVERYDAY.indexOf(it[0]) }.take(6)
    }

    /** Single characters whose reading equals [query] (tone/normalisation ignored). */
    fun charsOf(query: String, limit: Int = MAX_PER_READING): List<String> {
        if (query.isEmpty() || limit <= 0) return emptyList()
        return index().chars(syllable(query), limit, weight())
    }

    /** Shared immutable rows, in dictionary order. Cold callers must use a worker. */
    fun spellingTable(): Map<String, List<String>> = index().table

    /** All characters indexed under this exact reading, including polyphones. */
    fun exactCharacters(query: String): List<String> = index().all(syllable(query))

    /** Non-blocking view of the exact readings for the keyboard's current frame. */
    fun conflictingInitial(typed: Char, expected: Char, other: Char): Boolean =
        index?.conflictingInitial(typed, expected, other) == true

    fun exactCharactersIfReady(query: String): List<String>? = index?.all(syllable(query))

    /** Characters whose reading starts with [prefix] (used for single-letter input like `h`). */
    suspend fun charsForPrefix(prefix: String, limit: Int = MAX_PER_READING): List<String> =
        rankedOnWorker(prefix, limit, prefixMatch = true)

    suspend fun rankedOnWorker(query: String, limit: Int, prefixMatch: Boolean): List<String> =
        withContext(prefixWorker) {
            val key = syllable(query)
            if (key.isEmpty() || limit <= 0) return@withContext emptyList()
            val score = weight(independent = true)
            val rank: (String) -> Float = {
                ensureActive()
                score(it)
            }
            if (prefixMatch) index().prefixChars(key, limit, rank)
            else index().chars(key, limit, rank)
        }

    /** True when some reading with characters encodes to [digits]. */
    fun hasDigits(digits: String): Boolean {
        if (digits.isEmpty()) return false
        return digitReadings().containsKey(digits)
    }

    /** Single characters whose reading encodes to [digits], ranked by corpus frequency. */
    fun charsForDigits(digits: String, limit: Int = MAX_PER_READING): List<String> {
        if (digits.isEmpty() || limit <= 0) return emptyList()
        val readings = digitReadings()[digits].orEmpty()
        if (readings.isEmpty()) return emptyList()
        val chars = LinkedHashSet<String>()
        val index = index()
        for (reading in readings) chars.addAll(index.all(reading))
        val scorer = weight()
        return SyllableCharIndex.rankOnce(chars, limit, scorer)
    }

    /** Avoid filling the whole first page with only the automatically guessed reading. */
    fun otherReadings(digits: String, displayed: String?): List<String> {
        val table = index ?: return emptyList()
        if (digits.length !in 2..5) return emptyList()
        val readings = digitReadings()[digits] ?: return emptyList()
        val alternatives = readings.filterNot { it == displayed }.map { table.all(it) }
        if (alternatives.isEmpty()) return emptyList()
        val window = (0..7).flatMap { rank -> alternatives.mapNotNull { it.getOrNull(rank) } }
        return NineKeyExactReading.alternativeWindow(window.distinct())
    }

    fun trimQueries() {
        workerReader = null
        index?.clearCache()
        digitCache = null
    }

    private fun digitReadings(): Map<String, List<String>> {
        digitCache?.let { return it }
        val groups = index().keys().groupBy(NineKeyCandidateRules::encodeDigits).filterKeys { it.isNotEmpty() }
        digitCache = groups
        return groups
    }

    /** Short codes (e.g. bj) may legitimately stand for initials. */
    fun preferLiteralReading(code: String): Boolean =
        code.length in 2..6 && code.all { it in 'a'..'z' } && !exactCharactersIfReady(code).isNullOrEmpty()

    /** True when [query] is a complete single-syllable reading we have characters for. */
    fun hasReading(query: String): Boolean {
        if (query.isEmpty()) return false
        val key = syllable(query)
        return key.isNotEmpty() && index().hasReading(key)
    }

    /**
     * D-07：所有可用的音节读音（已归一），供展开候选左列的「替代音节」用。
     *
     * 只读、按需懒加载词表；表没准备好时返回空集而不是抛异常。
     */
    fun syllableKeys(): Set<String> = runCatching { index().keys() }.getOrDefault(emptySet())

    /** 读音归一：去声调，`ü` 写成 26 键惯用的 `v`（`lǜ -> lv`）。 */
    private fun syllable(query: String): String = SyllableCharIndex.normalizeReading(query)

    /**
     * 排名权重。语言模型未加载时返回常数 0（保持表顺序），并在它第一次变成可用时清掉旧缓存。
     */
    private fun weight(independent: Boolean = false): (String) -> Float {
        val lm = WordBigramProvider.get()?.takeIf { it.isLoaded } ?: return { 0f }
        if (!rankedWithLanguageModel) {
            rankedWithLanguageModel = true
            index?.clearCache()
        }
        val reader = if (independent) workerReader ?: lm.openIndependent().also { workerReader = it } else lm
        return reader::unigram
    }

    private fun index(): SyllableCharIndex {
        index?.let { return it }
        synchronized(this) {
            index?.let { return it }
            val built = SyllableCharIndex(loadTable())
            digitCache = null
            index = built
            return built
        }
    }

    private fun loadTable(): Map<String, List<String>> {
        val legacy = runCatching { HandwritingPinyin.readingMap() }.getOrNull().orEmpty()
            .also { readings = it }
        val primary = runCatching {
            appContext.assets.open(TABLE_ASSET).bufferedReader().useLines { lines ->
                SyllableCharIndex.parseTable(lines)
            }
        }.getOrNull()
        return SyllableCharIndex.choose(primary) { SyllableCharIndex.legacyIndex(legacy) }
    }
}
