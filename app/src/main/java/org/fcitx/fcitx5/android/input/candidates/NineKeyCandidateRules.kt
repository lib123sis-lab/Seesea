/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape

internal object NineKeyCandidateRules {

    /**
     * `Fcitx::sendNineKeyKey` (and the native decoder behind it) accepts at most 96 ASCII
     * characters per call, see docs/development-v058/iteration18/nine-key-20261022/
     * NATIVE_DECODER.md. Keep the local buffer in sync so a truncated engine composition is
     * never described by a longer local one.
     */
    const val MAX_DIGITS = 96

    /** DebugBus tag telling the strip which layer produced a candidate (dp/rule/engine/assoc). */
    const val CHIP_SOURCE_TAG = "ninekey.chip.source"

    // DP-1: segmentation tuning. These live here so the segmenter, the keyboard probes and the
    // tests share one source; [NineKeySegmenter.SegmentOptions] carries per-call overrides
    // (B44/B45/B49/B56 in docs/development-v058/ninekey-improvement-plan-20261122.md).
    object Dp {
        /** Beam width kept while extending a run and in the final result. */
        const val TOP_K = 12

        /** Paths scoring more than this below the best beam are discarded (natural-log units). */
        const val RELATIVE_SCORE_THRESHOLD = 10.0

        /** Penalty applied to a digit consumed as a bare initial by the mixed fallback. */
        const val INITIAL_PENALTY = -6.0

        /** Readings kept per code: one-digit codes are denser than longer ones. */
        const val FAN_OUT_SINGLE = 8
        const val FAN_OUT_MULTI = 6

        /** Provisional beam budget multiplier while a run is still being extended. */
        const val BEAM_BUDGET_FACTOR = 6

        /** Fuzzy spelling variants kept per reading. */
        const val FUZZY_VARIANTS = 2
    }

    /**
     * Soft cap for one digit run. Kept as a single tunable constant: the strip scrolls, and a
     * zero-result report from the field is much cheaper to debug when this is not welded into
     * several tables at once.
     */
    const val MAX_CANDIDATES = 32
    /** 句级候选的最长汉字数（九键整句兜底用，避免超长词条进候选条）。 */
    private const val MAX_SENTENCE_CHARS = 6

    /** One digit is a plain pinyin syllable; shorthands there would only flood the strip. */
    const val MIN_DIGITS = 2

    /** Two/three letter shorthands (`xs`, `xk`) are too ambiguous to publish unranked. */
    const val MIN_ABBREVIATION_LENGTH = 4

    /**
     * B：一位数字只给单字页 + 至多两条高频词。
     *
     * 一位键上有 3–4 个字母、几十个同键词，整屏灌进去只会把单字挤没；用户在这一档的真实
     * 需求是「先挑字，必要时挑一两个常用词」。
     */
    const val SINGLE_DIGIT_WORD_LIMIT = 2

    /**
     * B：两位以内的串必须查 index 桶（含简拼）。两位键对应的音节很多，只走「字母/首字母」
     * 路径会把 `nb`（牛逼）、`ma`（码）这类整词丢掉。
     */
    const val SHORT_INDEX_DIGITS = 2

    /**
     * Upper bound per table key, protects against a malformed/oversized asset line. Exposed so
     * tests can assert the truncation behavior without duplicating the tuning value.
     */
    /** One key may hold more words than the strip shows; the 32 cap feeds the expanded page. */
    const val MAX_WORDS_PER_KEY = 40

    /**
     * Above this many digits a buffer is only published when it matches a table key **exactly**.
     * Long runs are usually mistyped or leftover digits; falling back to a shorter prefix (or to
     * the previous run's list while the bar catches up) is how "候选与拼音不对应" appears. The
     * tables are looked up by exact key, so this guard also documents that contract for future
     * ranking/prefix work.
     */
    const val LONG_BUFFER_DIGITS = 24

    /** Shortest digit run for which two known phrases may be combined into one candidate (F8). */
    const val MIN_SEGMENT_DIGITS = 8

    /**
     * How many split points are probed when combining two segments (F8). Each probe costs two
     * table lookups, so this caps the extra work of an unmatched long run to a few microseconds.
     */
    const val MAX_SEGMENT_SPLITS = 3

    /** Words taken from each side of a split; prefix × suffix combos stay small and readable. */
    const val MAX_SEGMENT_WORDS = 2

    // FUN-1: sentence layer ---------------------------------------------------------------

    /** Shortest digit run for which 2–4 known words are chained into one sentence candidate. */
    const val MIN_SENTENCE_DIGITS = 6

    /** How many known words one composed sentence may contain. */
    const val MAX_SENTENCE_SEGMENTS = 4

    /** Sentence candidates appended after the word-level strip. */
    const val MAX_SENTENCE_CANDIDATES = 4

    /**
     * Hard cap on table lookups while composing sentences for one key press. The walk is a
     * depth-first search over split points, so this is what keeps the worst case (a long run
     * made only of two-digit keys) bounded and well under a millisecond.
     */
    const val MAX_SENTENCE_PROBES = 48

    private fun digitOf(c: Char): Char? = when (c) {
        in 'a'..'c' -> '2'
        in 'd'..'f' -> '3'
        in 'g'..'i' -> '4'
        in 'j'..'l' -> '5'
        in 'm'..'o' -> '6'
        in 'p'..'s' -> '7'
        in 't'..'v' -> '8'
        in 'w'..'z' -> '9'
        else -> null
    }

    /**
     * T9 digits of the latin letters of [text]. Digits the user already typed are kept as-is:
     * [text] is sometimes the raw nine-key buffer (`5259`) or a golden input, and dropping its
     * digits would turn a valid run into an empty query. Anything else (spaces, punctuation) is
     * skipped.
     */
    fun encodeDigits(text: String): String = buildString {
        for (raw in text) {
            val c = raw.lowercaseChar()
            if (c in '2'..'9') {
                append(c)
                continue
            }
            val digit = digitOf(c) ?: continue
            append(digit)
        }
    }

    /**
     * Append a nine-key digit, or return [buffer] unchanged when the key is not a digit or the
     * buffer already reached [MAX_DIGITS] (the engine would ignore that key anyway).
     */
    fun appendDigit(buffer: String, key: Char): String = when {
        key !in '2'..'9' -> buffer
        buffer.length >= MAX_DIGITS -> buffer
        else -> buffer + key
    }

    /** Drop the last digit; empty buffers stay empty (Backspace must not crash). */
    fun dropLast(buffer: String): String = if (buffer.isEmpty()) buffer else buffer.dropLast(1)

    private fun splitWords(raw: String): List<String> = raw.split('|')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    private fun indexKey(raw: String): String? {
        val key = raw.trim()
        if (key.length < MIN_DIGITS || key.length > MAX_DIGITS) return null
        return key.takeIf { k -> k.all { it in '2'..'9' } }
    }

    private fun buildTable(entries: Sequence<Pair<String, String>>): NineKeyTable =
        NineKeyTable.of(entries)

    /**
     * Parse `t9-index.txt` (`digits=word|word`) into the compact read-only table used by the
     * typing path (E4). Invalid keys and empty word lists are skipped so a corrupted asset
     * degrades to "no built-in phrases" instead of crashing the keyboard.
     */
    private fun indexEntries(lines: Sequence<String>): Sequence<Pair<String, String>> =
        lines.mapNotNull { line ->
            val eq = line.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            val key = indexKey(line.substring(0, eq)) ?: return@mapNotNull null
            key to splitWords(line.substring(eq + 1))
        }.flatMap { (key, words) -> words.asSequence().map { key to it } }

    /** Table view of `t9-index.txt`, used by the keyboard at runtime. */
    fun parseIndexTable(lines: Sequence<String>): NineKeyTable = buildTable(indexEntries(lines))

    /**
     * Map view of `t9-index.txt`, kept for tests/diagnostics. Keys are returned sorted (the
     * table is indexed by key), words keep their file order inside a key.
     */
    /**
     * PLAN3 #1: the shipped t9 table declares its schema version in a leading comment line so a
     * future update can be rejected (or migrated) instead of silently mis-parsed. Version 1 means
     * "no header", which is what every build before this one shipped.
     */
    const val INDEX_SCHEMA_VERSION = 2

    fun indexVersion(lines: Sequence<String>): Int =
        lines.firstOrNull { it.startsWith("#t9-index v") }
            ?.removePrefix("#t9-index v")
            ?.trim()
            ?.toIntOrNull()
            ?: 1

    fun parseIndex(lines: Sequence<String>): Map<String, List<String>> =
        parseIndexTable(lines).asMap()

    /**
     * PLAN4 #12: keep only the nine-key digits of [raw]. The engine preedit can carry letters or
     * punctuation (`97a`, `97a的`), and a run must degrade to its longest digit prefix instead of
     * being dropped as a whole.
     */
    fun digitsOnly(raw: String): String = buildString(raw.length) {
        for (c in raw) if (c in '2'..'9') append(c)
    }

    /**
     * B：一位数字的「词」部分。单字页由键盘自己出，这里只给 index 里以该键开头的常用词，
     * 且最多 [limit] 条（默认 [SINGLE_DIGIT_WORD_LIMIT]），避免一位键把整屏灌满同键长词。
     *
     * index 表按「每音节首字母」建键（`64`→你好），所以一位键只能走前缀：`2` 会命中 `28`(bu)、
     * `74`(shi) 等桶里的词；这些词仍然要过读音形状校验，由调用方完成。
     */
    fun singleDigitWords(
        index: NineKeyTable,
        digits: String,
        limit: Int = SINGLE_DIGIT_WORD_LIMIT,
    ): List<String> {
        if (digits.length != 1 || limit <= 0) return emptyList()
        val out = ArrayList<String>(limit)
        index.appendPrefixWords(digits, out, limit)
        dedupeInPlace(out)
        return out
    }

    /**
     * B：两位以内的串必须查这一桶。index 表按「每音节首字母」建键，两位键既能命中 `ma`
     * 这类单音节词，也能命中 `nb`→牛逼 这种简拼词。
     */
    fun indexBucketWords(index: NineKeyTable, digits: String, limit: Int = MAX_CANDIDATES): List<String> {
        if (digits.isEmpty() || limit <= 0) return emptyList()
        val out = ArrayList<String>(minOf(limit, 8))
        index.appendWords(digits, out, limit)
        dedupeInPlace(out)
        return out
    }

    /** Promote only initials corroborated by two independent indexes. Never use
     * bucket position as a frequency estimate for colliding phone digits. */
    fun confirmedInitials(table: NineKeyLexicon.Snapshot, digits: String): String? {
        val daily = table.full.dailyShortWords(digits)
        if (daily.isNotEmpty() && digits.length in 2..4) {
            val hot = ArrayList<String>()
            table.shortHotwords.appendWords(digits, hot, 64)
            val verified = daily.filter { it.length == digits.length && it in hot }
            if (verified.size == 1) return verified.first()
            val best = verified.maxByOrNull(table.full::weightOf)
            if (best != null && verified.count { table.full.weightOf(it) == table.full.weightOf(best) } == 1) {
                return best
            }
        }
        if (digits.length < 5) return null
        val explicit = ArrayList<String>()
        table.abbrev.appendWords(digits, explicit, 2)
        val word = explicit.singleOrNull()?.takeIf { it.length == digits.length } ?: return null
        return word.takeIf { indexBucketWords(table.index, digits, 1).firstOrNull() == it }
    }

    /** Keep the original bucket budget intact while admitting verified daily initials. */
    fun wholeInitials(index: NineKeyTable, digits: String, full: NineKeyFull): List<String> {
        val original = indexBucketWords(index, digits, 32)
        val daily = full.dailyShortWords(digits)
        return if (daily.isEmpty()) original else (daily + original).distinct()
    }

    /** B：这一档是否必须走 index 桶（两位及以下）。 */
    fun needsIndexBucket(digits: String): Boolean = digits.length <= SHORT_INDEX_DIGITS

    /**
     * Parse `ninekey/t9-abbrev.tsv` (`digits<TAB>word`) into a table. This is the only source that
     * knows vowel-less abbreviations such as `97 -> 战双`, so it is parsed separately from the
     * `t9-index.txt` phrase table.
     */
    fun parseAbbrevTable(lines: Sequence<String>): NineKeyTable = buildTable(
        lines.mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val key = indexKey(line.substring(0, tab)) ?: return@mapNotNull null
            val word = line.substring(tab + 1).trim()
            if (word.isEmpty()) return@mapNotNull null
            key to word
        }
    )

    /**
     * #1: no-vowel shorthand fallback for runs the syllable inventory cannot split
     * (`97 -> 战双`, `5259 -> 可不可以`, `53543 -> 克尔凯郭尔`). The dedicated abbreviation table
     * wins, then words whose **整串拼音** exactly matches the run, then the exact index bucket
     * (`57 -> 沮丧/两球`), then words whose key merely starts with the run, and only then the
     * phrase/English tables.
     *
     * 为什么整串精确要排在 index 桶之前：index 的键是「首字母」，`28926` 这一桶装的是
     * 船体型表面 / 侧头锡伯鲶 / 北屯文昌庙 / 阿特希埃梅（每个音节首字母恰好都是 28926），
     * 而 `buyao → 不要` 在 t9-full 的同一个 `28926` 桶首位。旧顺序让五音节首字母巧合压在整词
     * 前面；2026-12-03 在 golden 的 word/phrase 1606 行上实测，把 full-exact 提到 index 之前
     * 后首选项命中 1050 → 1304、前三 1223 → 1497，且没有任何一行变差。
     *
     * [full] 为空时行为完全不变（老调用方不受影响）。
     */
    fun shorthandFallback(
        digits: String,
        phrases: NineKeyTable,
        index: NineKeyTable,
        english: NineKeyTable,
        abbrev: NineKeyTable,
        full: NineKeyFull? = null,
        limit: Int = MAX_CANDIDATES
    ): List<String> {
        if (limit <= 0) return emptyList()
        val run = digitsOnly(digits)
        if (run.length < MIN_DIGITS) return emptyList()
        val out = ArrayList<String>(minOf(limit, 8))
        // A short ASCII abbreviation explicitly indexed with its own spelling is an
        // exact match. Do not promote unrelated Latin predictions from the prefix scan.
        if (run.length in 2..3 && full != null) {
            full.exactEntries(run).firstOrNull { (word, reading) ->
                word.length == run.length && word.all { it in 'a'..'z' } &&
                    reading.replace("'", "") == word && encodeDigits(word) == run
            }?.let { out.add(it.first) }
        }
        abbrev.appendWords(run, out, limit)
        dedupeInPlace(out)
        if (full != null && out.size < limit) {
            full.appendExact(run, out, max = limit - out.size)
        }
        dedupeInPlace(out)
        full?.dailyShortWords(run)?.forEach { if (out.size < limit && it !in out) out.add(it) }
        if (out.size < limit) index.appendWords(run, out, limit - out.size)
        dedupeInPlace(out)
        // Custom shorthands (and emoji) are exact matches for this run; they must not be crowded
        // out by the prefix scan below, which can always fill every remaining slot.
        if (out.size < limit) phrases.appendWords(run, out, limit - out.size)
        dedupeInPlace(out)
        if (out.size < limit) english.appendWords(run, out, limit - out.size)
        dedupeInPlace(out)
        if (out.size < limit) index.appendPrefixWords(run, out, limit - out.size)
        dedupeInPlace(out)
        return out.take(limit)
    }

    /**
     * Parse `customphrase` (`abbrev,frequency=word`) into `digits -> word` pairs. Lines shorter
     * than [MIN_ABBREVIATION_LENGTH] letters are dropped (they collide with too many words);
     * comments (`#`) and malformed lines are skipped.
     *
     * 用户自定义短语（`data/pinyin/customphrase`）走 [phrasePairs] 时把门槛降到 2 个字母：
     * 用户自己维护的缩写本来就短（`xk`、`xs`），四字母门槛会把它们整批丢掉，导致九键
     * 看不到自定义短语。内置表仍用默认门槛，避免短缩写污染内置候选。
     */
    private fun phraseEntries(
        lines: Sequence<String>,
        minAbbreviationLength: Int = MIN_ABBREVIATION_LENGTH,
    ): Sequence<Pair<String, String>> =
        lines.mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
            val comma = line.indexOf(',')
            val eq = line.indexOf('=')
            if (comma <= 0 || eq <= comma) return@mapNotNull null
            val order = line.substring(comma + 1, eq).trim().toIntOrNull() ?: return@mapNotNull null
            if (order <= 0) return@mapNotNull null
            val abbrev = line.substring(0, comma).trim().lowercase()
            if (abbrev.length < minAbbreviationLength) return@mapNotNull null
            if (!abbrev.all { it in 'a'..'z' }) return@mapNotNull null
            val word = line.substring(eq + 1).trim()
            if (word.isEmpty()) return@mapNotNull null
            val digits = encodeDigits(abbrev)
            if (digits.length < MIN_DIGITS) return@mapNotNull null
            digits to word
        }

    /** `customphrase` -> `digits -> word` pairs; [minAbbreviationLength] lets the user file keep short keys. */
    internal fun commonPairs(lines: Sequence<String>): Sequence<Pair<String, String>> =
        lines.mapNotNull { line ->
            val key = line.substringBefore('\t')
            val word = line.substringAfter('\t', "")
            if (word.isBlank() || key.length < 4 || key.any { it !in 'a'..'z' }) null
            else encodeDigits(key) to word
        }

    fun phrasePairs(
        lines: Sequence<String>,
        minAbbreviationLength: Int = MIN_ABBREVIATION_LENGTH,
    ): Sequence<Pair<String, String>> = phraseEntries(lines, minAbbreviationLength)

    /** Table view of `customphrase`, used by the keyboard at runtime. */
    fun parsePhrasesTable(lines: Sequence<String>): NineKeyTable = buildTable(phraseEntries(lines))

    /** Map view of `customphrase`, kept for tests/diagnostics. */
    fun parsePhrases(lines: Sequence<String>): Map<String, List<String>> =
        parsePhrasesTable(lines).asMap()

    /** `t9-en.txt` -> `digits -> word`, keyed by the full T9 digits of each whole word. */
    private fun englishEntries(lines: Sequence<String>): Sequence<Pair<String, String>> =
        lines.mapNotNull { raw ->
            val word = raw.trim().lowercase()
            if (word.isEmpty() || !word.all { it in 'a'..'z' }) return@mapNotNull null
            val digits = encodeDigits(word)
            if (digits.length < MIN_DIGITS) return@mapNotNull null
            digits to word
        }

    /** Table view of `t9-en.txt`, used by the keyboard at runtime. */
    fun parseEnglishTable(lines: Sequence<String>): NineKeyTable = buildTable(englishEntries(lines))

    /** Map view of `t9-en.txt`, kept for tests/diagnostics. */
    fun parseEnglish(lines: Sequence<String>): Map<String, List<String>> =
        parseEnglishTable(lines).asMap()

    /**
     * Local candidates for [digits], in a stable priority order: custom shorthands, built-in
     * t9-index phrases, then English words. Duplicates keep their first (highest priority)
     * position and at most [limit] candidates are returned; buffers shorter than
     * [MIN_DIGITS] yield nothing.
     *
     * [ranking] is the runtime usage memory (F1/F7): words the user already chose for this run
     * are moved to the front (their count/recency order is kept), everything else keeps the
     * table order. Words that are no longer offered are ignored.
     *
     * A buffer longer than [LONG_BUFFER_DIGITS] must hit a table key exactly: no prefix fallback
     * is allowed there, otherwise a long mistyped run would keep describing an older/shorter
     * composition in the strip. Buffers between [MIN_SEGMENT_DIGITS] and [LONG_BUFFER_DIGITS]
     * also get up to a few two-segment combinations (F8), appended after the exact matches.
     *
     * [sentences] enables the FUN-1 sentence layer: when the run has no exact table key, up to
     * [MAX_SENTENCE_CANDIDATES] chains of 2–[MAX_SENTENCE_SEGMENTS] known words are appended.
     * It is a keyboard preference, disabled in unit tests that assert the word-level contract.
     */
    fun candidatesFor(
        digits: String,
        phrases: NineKeyTable,
        index: NineKeyTable,
        english: NineKeyTable,
        ranking: List<String> = emptyList(),
        limit: Int = MAX_CANDIDATES,
        sentences: Boolean = false,
        full: NineKeyFull? = null
    ): List<String> {
        if (digits.length < MIN_DIGITS || limit <= 0) return emptyList()
        // Beyond LONG_BUFFER_DIGITS only an exact table hit is published (see the constant).
        if (digits.length > LONG_BUFFER_DIGITS &&
            !phrases.hasKey(digits) && !index.hasKey(digits) && !english.hasKey(digits)
        ) return emptyList()
        val candidates = ArrayList<String>(minOf(limit, 8))
        // Custom phrases are pinned to the second slot (product rule: `xs` -> 2nd = 🤣), so keep
        // them aside while the tables fill the list, then splice them in after the first word.
        val phraseWords = ArrayList<String>(2)
        phrases.appendWords(digits, phraseWords, 2)
        fun collect(table: NineKeyTable) {
            if (candidates.size >= limit) return
            table.appendWords(digits, candidates, limit - candidates.size)
            dedupeInPlace(candidates)
        }
        collect(index)
        dropOverlongWords(candidates, digits)
        // red-tests 审计 3: the index table is keyed by per-syllable initials, so a word whose
        // reading is longer than the run (`不是很理解啊` under `274552`) still arrives here. Drop
        // everything whose reading shape does not match the digits before it reaches the strip.
        if (full != null) NineKeyReadingShape.keepExact(candidates, digits, full)
        collect(english)
        dropOverlongWords(candidates, digits)
        // 整串命中短语（如 haliluya → 哈利路亚、digits 长度 == 音节数）时置顶：
        // 否则用户会先看到 DP 切出来的二字词，短语被挤到下拉很后面。
        val pinPhraseFirst = digits.length >= 5 && phraseWords.any { word ->
            word.any { ch -> ch in '\u4e00'..'\u9fff' }
        }
        applyRanking(candidates, ranking)
        if (phraseWords.isNotEmpty()) {
            val insertAt = if (pinPhraseFirst || candidates.isEmpty()) 0 else 1
            candidates.addAll(insertAt.coerceAtMost(candidates.size), phraseWords)
            dedupeInPlace(candidates)
        }
        appendSegmentCandidates(digits, phrases, index, english, candidates, limit)
        if (sentences && candidates.size < limit) {
            for (text in sentenceCandidates(digits, phrases, index, english, ranking, limit - candidates.size, full)) {
                // 句级候选只保留短组合：九键的「整句」是给常用短语兜底的，不能让表的超长条目
                // （如 `6364636432` 桶里 10 个汉字的长词）挤掉正常候选。
                if (text.codePointCount(0, text.length) > MAX_SENTENCE_CHARS) continue
                if (text !in candidates) candidates.add(text)
                if (candidates.size >= limit) break
            }
        }
        // 句级候选（[sentenceCandidates]）同样可能拼出比数字串更长的组合，最后统一再滤一次。
        dropOverlongWords(candidates, digits)
        return candidates
    }

    /** Map-based overload kept for tests/diagnostics; the typing path uses [NineKeyTable]. */
    fun candidatesFor(
        digits: String,
        phrases: Map<String, List<String>>,
        index: Map<String, List<String>>,
        english: Map<String, List<String>>,
        limit: Int = MAX_CANDIDATES
    ): List<String> = candidatesFor(
        digits,
        NineKeyTable.of(phrases),
        NineKeyTable.of(index),
        NineKeyTable.of(english),
        emptyList(),
        limit
    )

    /** Drop words whose character count exceeds the digit run: each character costs at least one digit. */
    private fun dropOverlongWords(list: MutableList<String>, digits: String) {
        val max = digits.length
        if (max <= 0) return
        list.removeAll { word ->
            word.codePointCount(0, word.length) > max &&
                word.any { it in '\u4e00'..'\u9fff' }
        }
    }

    /** Drop duplicate words in place; the first (highest priority) occurrence wins. */
    private fun dedupeInPlace(list: MutableList<String>) {
        var i = 0
        while (i < list.size) {
            var duplicate = false
            for (j in 0 until i) {
                if (list[j] == list[i]) {
                    duplicate = true
                    break
                }
            }
            if (duplicate) list.removeAt(i) else i++
        }
    }

    /** Move the words of [ranking] that are still offered to the front, keeping their order. */
    private fun applyRanking(candidates: MutableList<String>, ranking: List<String>) {
        if (ranking.isEmpty() || candidates.size < 2) return
        val ordered = ArrayList<String>(candidates.size)
        for (word in ranking) {
            if (word !in candidates || word in ordered) continue
            ordered.add(word)
        }
        if (ordered.isEmpty()) return
        for (word in candidates) if (word !in ordered) ordered.add(word)
        candidates.clear()
        candidates.addAll(ordered)
    }

    /** First [max] words of [digits] across the three tables, in priority order, deduped. */
    private fun firstWords(
        digits: String,
        phrases: NineKeyTable,
        index: NineKeyTable,
        english: NineKeyTable,
        into: MutableList<String>,
        max: Int
    ) {
        phrases.appendWords(digits, into, max)
        if (into.size < max) index.appendWords(digits, into, max - into.size)
        if (into.size < max) english.appendWords(digits, into, max - into.size)
        dedupeInPlace(into)
    }

    /**
     * F8: combine a known prefix with a known suffix of the same digit run, e.g. two shorthands
     * typed back to back. Only runs between [MIN_SEGMENT_DIGITS] and [LONG_BUFFER_DIGITS] are
     * considered, at most [MAX_SEGMENT_SPLITS] split points (longest prefix first) and at most
     * [MAX_SEGMENT_WORDS] words per side, so the extra work per keystroke stays bounded and the
     * combined text is readable instead of an arbitrary cartesian product.
     */
    private fun appendSegmentCandidates(
        digits: String,
        phrases: NineKeyTable,
        index: NineKeyTable,
        english: NineKeyTable,
        candidates: MutableList<String>,
        limit: Int
    ) {
        if (candidates.size >= limit) return
        if (digits.length < MIN_SEGMENT_DIGITS || digits.length > LONG_BUFFER_DIGITS) return
        val prefix = ArrayList<String>(MAX_SEGMENT_WORDS)
        val suffix = ArrayList<String>(MAX_SEGMENT_WORDS)
        var probes = 0
        for (length in digits.length - MIN_DIGITS downTo MIN_DIGITS) {
            if (probes >= MAX_SEGMENT_SPLITS || candidates.size >= limit) return
            probes++
            prefix.clear()
            suffix.clear()
            firstWords(digits.substring(0, length), phrases, index, english, prefix, MAX_SEGMENT_WORDS)
            if (prefix.isEmpty()) continue
            firstWords(digits.substring(length), phrases, index, english, suffix, MAX_SEGMENT_WORDS)
            if (suffix.isEmpty()) continue
            for (head in prefix) {
                for (tail in suffix) {
                    val combined = head + tail
                    if (combined in candidates) continue
                    candidates.add(combined)
                    if (candidates.size >= limit) return
                }
            }
        }
    }

    /**
     * FUN-1: chain 2–[MAX_SENTENCE_SEGMENTS] known words of [digits] into short sentences.
     *
     * Only used when the run has no exact table key: `64426` is answered by the built-in `你好`,
     * while a longer run such as `525996` (`可不可以` + `我`) has no single word and is best
     * described by a sentence. The depth-first walk tries every split whose parts are at least
     * [MIN_DIGITS] long, takes up to two words per part and stops after [MAX_SENTENCE_PROBES]
     * lookups, so the typing path stays bounded. Sentences with fewer parts score higher (a
     * `5259` + `96` reading beats `52` + `59` + `96`), and words the user already picked for
     * this run ([ranking]) break ties.
     *
     * Chinese words are concatenated; all-ASCII words are joined with a space so English
     * sentences stay readable.
     */
    fun sentenceCandidates(
        digits: String,
        phrases: NineKeyTable,
        index: NineKeyTable,
        english: NineKeyTable,
        ranking: List<String> = emptyList(),
        limit: Int = MAX_SENTENCE_CANDIDATES,
        full: NineKeyFull? = null
    ): List<String> {
        if (digits.length < MIN_SENTENCE_DIGITS || digits.length > LONG_BUFFER_DIGITS) return emptyList()
        if (limit <= 0) return emptyList()
        if (phrases.hasKey(digits) || index.hasKey(digits) || english.hasKey(digits)) return emptyList()
        val found = ArrayList<ScoredSentence>(16)
        val path = ArrayList<String>(MAX_SENTENCE_SEGMENTS)
        var probes = MAX_SENTENCE_PROBES
        fun walk(start: Int) {
            if (start == digits.length) {
                if (path.size >= 2) {
                    val text = joinSentence(path)
                    // m05416: a sentence cannot spell more characters than the digits it covers.
                    if (text.isNotEmpty() && text.length <= digits.length) {
                        val score = (MAX_SENTENCE_SEGMENTS - path.size) * 100 +
                            path.count { it in ranking } * 10
                        found.add(ScoredSentence(text, score, found.size))
                    }
                }
                return
            }
            if (path.size >= MAX_SENTENCE_SEGMENTS) return
            for (end in start + MIN_DIGITS..digits.length) {
                if (probes <= 0) return
                val rest = digits.length - end
                // A one-digit tail can never be a word (table keys are at least two digits).
                if (rest in 1 until MIN_DIGITS) continue
                probes--
                val span = digits.substring(start, end)
                val words = ArrayList<String>(2)
                firstWords(span, phrases, index, english, words, 2)
                // red-tests 审计 3: a chain part must spell the syllables it claims. Without this
                // the FUN-1 exit happily glues `a` onto `不是很理解` for the 13-digit run.
                if (full != null && words.isNotEmpty()) {
                    NineKeyReadingShape.keepExact(words, span, full)
                }
                if (words.isEmpty()) continue
                for (word in words) {
                    path.add(word)
                    walk(end)
                    path.removeAt(path.size - 1)
                }
            }
        }
        walk(0)
        if (found.isEmpty()) return emptyList()
        found.sortWith(compareByDescending<ScoredSentence> { it.score }.thenBy { it.order })
        val result = ArrayList<String>(minOf(limit, found.size))
        for (candidate in found) {
            if (candidate.text in result) continue
            result.add(candidate.text)
            if (result.size >= limit) break
        }
        if (result.isNotEmpty()) {
            DebugBus.record(
                DebugBus.Level.DEBUG,
                CHIP_SOURCE_TAG,
                "rule sentences=${result.size} digits=$digits",
            )
        }
        return result
    }

    private data class ScoredSentence(val text: String, val score: Int, val order: Int)

    /** Concatenate Chinese words; join all-ASCII words with a space (English sentences). */
    private fun joinSentence(words: List<String>): String {
        val allAscii = words.all { word -> word.all { it in 'a'..'z' } }
        return if (allAscii) words.joinToString(" ") else words.joinToString("")
    }
}
