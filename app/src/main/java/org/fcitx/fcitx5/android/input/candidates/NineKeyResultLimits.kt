/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

/** 2.2: tiered candidate quotas (singles, doubles, shorthand) within a 24–30 item strip. */
internal object NineKeyResultLimits {

    /** 清单 82/5：各层最小配额与总量区间。 */
    object TierQuotas {
        const val SINGLE = 8
        const val DOUBLE = 10

        /** 三字词配额默认不为 0，仅作为可配置项保留（需求未给固定值）。 */
        const val TRIPLE = 0
        const val SHORTHAND = 6
        const val TOTAL_MIN = 24
        const val TOTAL_MAX = 30
    }

    enum class Tier {
        SINGLE,
        DOUBLE,
        TRIPLE,
        OTHER,
    }

    fun tierOf(word: String): Tier = when (word.length) {
        1 -> Tier.SINGLE
        2 -> Tier.DOUBLE
        3 -> Tier.TRIPLE
        else -> Tier.OTHER
    }

    fun compose(
        ordered: List<String>,
        singles: List<String>,
        doubles: List<String>,
        shorthand: List<String>,
        singleSyllable: Boolean,
        limit: Int = 30,
    ): List<String> {
        val result = LinkedHashSet<String>(limit)
        if (singleSyllable) result += singles.take(8)
        result += ordered
        if (singles.isNotEmpty()) result += singles.take(8)
        if (doubles.isNotEmpty()) result += doubles.take(10)
        if (shorthand.isNotEmpty()) result += shorthand.take(6)
        for (word in ordered) {
            if (result.size >= 24) break
            result += word
        }
        return result.take(limit)
    }

    /**
     * 清单 5/82：按层配额合成最终候选序列（纯函数）。
     *
     * 先在 [ranked] 的既有顺序里“按层预留”：单字 [singleQuota] 个、双字 [doubleQuota] 个、
     * 三字 [tripleQuota] 个、简拼来源 [shorthandQuota] 个；再按 [ranked] 顺序补齐，直到
     * [totalMax]。输出始终保持 [ranked] 的全局顺序（不按层分组），因此首项仍是全表最高分，
     * 同时保证单字/双字/简拼的最低配额。候选不足 [totalMin] 时返回全部可用项。
     *
     * 去重：同一词只保留 [ranked] 中首次出现的位置。
     */
    fun composeByTier(
        ranked: List<NineKeyRanking.Ranked>,
        singleQuota: Int = TierQuotas.SINGLE,
        doubleQuota: Int = TierQuotas.DOUBLE,
        tripleQuota: Int = TierQuotas.TRIPLE,
        shorthandQuota: Int = TierQuotas.SHORTHAND,
        totalMin: Int = TierQuotas.TOTAL_MIN,
        totalMax: Int = TierQuotas.TOTAL_MAX,
    ): List<NineKeyRanking.Ranked> {
        if (ranked.isEmpty() || totalMax <= 0) return emptyList()
        require(singleQuota >= 0 && doubleQuota >= 0 && tripleQuota >= 0 && shorthandQuota >= 0) {
            "tier quotas must be non-negative"
        }
        require(totalMin in 0..totalMax) { "totalMin must be within 0..totalMax" }

        val unique = LinkedHashMap<String, NineKeyRanking.Ranked>(ranked.size)
        for (candidate in ranked) {
            if (candidate.word.isBlank()) continue
            if (unique[candidate.word] == null) unique[candidate.word] = candidate
        }
        val ordered = unique.values.toList()
        val picked = LinkedHashSet<String>(totalMax)

        fun reserve(quota: Int, predicate: (NineKeyRanking.Ranked) -> Boolean) {
            if (quota <= 0) return
            var taken = 0
            for (candidate in ordered) {
                if (taken >= quota) break
                if (candidate.word in picked || !predicate(candidate)) continue
                picked += candidate.word
                taken++
            }
        }

        reserve(singleQuota) { it.word.length == 1 }
        reserve(doubleQuota) { it.word.length == 2 }
        reserve(tripleQuota) { it.word.length == 3 }
        reserve(shorthandQuota) { it.source == NineKeyRanking.Source.ABBREV }

        for (candidate in ordered) {
            if (picked.size >= totalMax) break
            picked += candidate.word
        }

        return ordered.asSequence()
            .filter { it.word in picked }
            .take(totalMax)
            .toList()
    }

    /**
     * 清单 6：按输入数字串长度自适应的分层配额。
     *
     * - 1 位：单字 24，不掺词；
     * - 2 位：单字 12 + 词 12；
     * - 3 位：单字 6 + 词 18；
     * - ≥4 位：词 24 + 前缀 6。
     *
     * 输出总数仍在 24–30，精确词保持 [ranked] 里的原始首位（本函数不改变全局相对顺序）。
     */
    data class LengthQuotas(
        val singles: Int,
        val words: Int,
        val prefixes: Int,
        val total: Int,
    )

    fun quotasForDigits(digitsLength: Int): LengthQuotas = when {
        digitsLength <= 1 -> LengthQuotas(singles = 24, words = 0, prefixes = 0, total = 24)
        digitsLength == 2 -> LengthQuotas(singles = 12, words = 12, prefixes = 0, total = 24)
        digitsLength == 3 -> LengthQuotas(singles = 6, words = 18, prefixes = 0, total = 24)
        else -> LengthQuotas(singles = 0, words = 24, prefixes = 6, total = 30)
    }

    fun composeAdaptiveByLength(
        ranked: List<NineKeyRanking.Ranked>,
        digitsLength: Int,
    ): List<NineKeyRanking.Ranked> {
        if (ranked.isEmpty()) return emptyList()
        val quotas = quotasForDigits(digitsLength)
        val unique = LinkedHashMap<String, NineKeyRanking.Ranked>(ranked.size)
        for (candidate in ranked) {
            if (candidate.word.isBlank()) continue
            if (unique[candidate.word] == null) unique[candidate.word] = candidate
        }
        val ordered = unique.values.toList()
        val picked = LinkedHashSet<String>(quotas.total)

        // 精确命中永远优先（且不受配额影响），并计入对应层级的配额。
        var exactSingles = 0
        var exactWords = 0
        var exactPrefixes = 0
        for (candidate in ordered) {
            if (picked.size >= quotas.total) break
            if (candidate.source != NineKeyRanking.Source.EXACT) continue
            picked += candidate.word
            when {
                candidate.source == NineKeyRanking.Source.PREFIX -> exactPrefixes++
                candidate.word.length == 1 -> exactSingles++
                else -> exactWords++
            }
        }

        fun reserve(quota: Int, predicate: (NineKeyRanking.Ranked) -> Boolean) {
            if (quota <= 0) return
            var taken = 0
            for (candidate in ordered) {
                if (taken >= quota || picked.size >= quotas.total) break
                if (candidate.word in picked || !predicate(candidate)) continue
                picked += candidate.word
                taken++
            }
        }

        reserve(quotas.singles - exactSingles) {
            it.word.length == 1 && it.source != NineKeyRanking.Source.EXACT
        }
        reserve(quotas.words - exactWords) {
            it.word.length > 1 && it.source != NineKeyRanking.Source.PREFIX &&
                it.source != NineKeyRanking.Source.EXACT
        }
        reserve(quotas.prefixes - exactPrefixes) { it.source == NineKeyRanking.Source.PREFIX }

        // 1 位只收单字；其余长度可用剩余候选补齐到配额总数。
        val pool = if (digitsLength <= 1) ordered.filter { it.word.length == 1 } else ordered
        for (candidate in pool) {
            if (picked.size >= quotas.total) break
            picked += candidate.word
        }
        // 候选不足时尽量凑到总量下限 24（1 位仍只收单字）。
        for (candidate in pool) {
            if (picked.size >= TierQuotas.TOTAL_MIN) break
            picked += candidate.word
        }

        // 格式候选（英文原词、表情）最多占 [FORMAT_SLOTS] 个名额，省下来的位置让给中文词：
        // 长数字串时 t9-full 桶里常混着 ascii 词与表情，它们不该把「下一个可能的中文词」挤掉。
        val capped = LinkedHashSet<String>(quotas.total)
        var formats = 0
        for (candidate in ordered) {
            if (candidate.word !in picked) continue
            if (isFormatCandidate(candidate)) {
                if (formats >= FORMAT_SLOTS) continue
                formats++
            }
            capped += candidate.word
        }
        if (capped.size < quotas.total) {
            for (candidate in ordered) {
                if (capped.size >= quotas.total) break
                if (candidate.word in capped) continue
                if (isFormatCandidate(candidate)) continue
                capped += candidate.word
            }
        }
        // 兜底：如果整条候选几乎全是格式候选（英文表 + 表情），上面两步都补不出东西，
        // 候选条会缩到只剩 2 条。宁可少了「中文优先」的整洁，也不能把候选条缩短。
        if (capped.size < quotas.total) {
            for (candidate in ordered) {
                if (capped.size >= quotas.total) break
                if (candidate.word in capped) continue
                capped += candidate.word
            }
        }

        return ordered.asSequence()
            .filter { it.word in capped }
            .take(quotas.total)
            .toList()
    }

    fun composeAdaptiveWords(
        ranked: List<NineKeyRanking.Ranked>,
        digitsLength: Int,
    ): List<String> = composeAdaptiveByLength(ranked, digitsLength).map { it.word }

    // ---------------------------------------------------------------------------------------
    // 清单 4：候选分层（精确/常用/前缀/简拼/单字/英文/表情）与连续段分组
    // ---------------------------------------------------------------------------------------

    enum class CandidateTier { EXACT, COMMON, PREFIX, SHORTHAND, SINGLE, ENGLISH, EMOJI }

    /**
     * 候选条里最多留几个格式候选（英文原词、表情）。
     *
     * 格式候选不参与「哪个词更准」的比较，只作补充；给它们固定 2 个位置，剩下的给中文词。
     */
    const val FORMAT_SLOTS = 2

    /**
     * 给一条已排序候选打 tier。优先级按「来源最可信」判断：EXACT 永远最高；ASCII 英文词与
     * 表情是格式类，优先于长度分类；普通来源按 PREFIX / ABBREV / 单字 / 其余词归类。
     */
    fun classify(word: String, source: NineKeyRanking.Source): CandidateTier = when {
        source == NineKeyRanking.Source.EXACT -> CandidateTier.EXACT
        isEmojiWord(word) -> CandidateTier.EMOJI
        isAsciiWord(word) -> CandidateTier.ENGLISH
        source == NineKeyRanking.Source.PREFIX -> CandidateTier.PREFIX
        source == NineKeyRanking.Source.ABBREV -> CandidateTier.SHORTHAND
        word.length == 1 -> CandidateTier.SINGLE
        else -> CandidateTier.COMMON
    }

    private fun isAsciiWord(word: String): Boolean =
        word.length >= 2 && word.all { it in 'a'..'z' || it in 'A'..'Z' }

    /** 格式候选判定，供配额阶段使用；与 [classify] 的 ENGLISH / EMOJI 两档保持同一口径。 */
    private fun isFormatCandidate(candidate: NineKeyRanking.Ranked): Boolean {
        val tier = classify(candidate.word, candidate.source)
        return tier == CandidateTier.ENGLISH || tier == CandidateTier.EMOJI
    }

    /**
     * 格式候选（英文原词、表情）排到词之后，其余候选相对顺序完全不变。
     *
     * 展开窗是一张网格：`hello` / `😀` 夹在「你好」和「你们」中间时，用户扫读会被打断，而且
     * 格式候选本来就不该参与「哪个词更准」的比较。这里只做一次稳定分区，不重新打分。
     */
    fun formatsLast(words: List<String>): List<String> {
        if (words.size < 2) return words
        val formats = ArrayList<String>(2)
        val plain = ArrayList<String>(words.size)
        for (word in words) {
            if (isEmojiWord(word) || isAsciiWord(word)) formats += word else plain += word
        }
        if (formats.isEmpty()) return words
        return plain + formats
    }

    private fun isEmojiWord(word: String): Boolean {
        if (word.isEmpty() || word.length > 4) return false
        val first = word[0]
        if (first.isHighSurrogate()) return true
        return first.code in 0x2600..0x27BF || first.code in 0x2B00..0x2BFF ||
            first.code in 0x1F000..0x1FAFF || first.code in 0xFE00..0xFE0F
    }

    /** 只关心最终上屏顺序时的便捷包装。 */
    fun composeByTierWords(
        ranked: List<NineKeyRanking.Ranked>,
        singleQuota: Int = TierQuotas.SINGLE,
        doubleQuota: Int = TierQuotas.DOUBLE,
        tripleQuota: Int = TierQuotas.TRIPLE,
        shorthandQuota: Int = TierQuotas.SHORTHAND,
        totalMin: Int = TierQuotas.TOTAL_MIN,
        totalMax: Int = TierQuotas.TOTAL_MAX,
    ): List<String> = composeByTier(
        ranked = ranked,
        singleQuota = singleQuota,
        doubleQuota = doubleQuota,
        tripleQuota = tripleQuota,
        shorthandQuota = shorthandQuota,
        totalMin = totalMin,
        totalMax = totalMax,
    ).map { it.word }
}
