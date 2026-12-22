/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import android.content.Context
import org.fcitx.fcitx5.android.data.ranking.FuzzyPreference
import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner

/**
 * 学习式模糊音的「召回」侧：把用户已经学出来的模糊对（zh/z、ch/c、sh/s、n/l、an/ang…）
 * 真的变成候选，而不只是调 [org.fcitx.fcitx5.android.input.candidates.SyllableAligner] 的权重。
 *
 * 设计约束：
 *  - 只查单音节（`chi`、`zhi` 这类），不建全量 pinyin→word 反查表（35–45MB），
 *    而是把变体音节编码成数字键后用 [NineKeyFull.appendExact] 精确取词；
 *  - 只有学习权重达到 [MIN_WEIGHT] 的模糊对才参与召回，默认关闭的行为保持不变；
 *  - 产出数量很小（[MAX_RESULTS]），排在精确候选之后，避免把正确读音挤掉。
 */
internal object FuzzyRecall {

    /** 低于这个权重不召回：一次选词只产生 ~0.25，需要重复几次才算「学出来了」。 */
    private const val MIN_WEIGHT = 0.30

    private const val MAX_RESULTS = 3
    private const val DIRECTIONS = "local_fuzzy_direction"

    @Synchronized fun observe(context: Context, typed: String, chosen: String) {
        val policy = CorrectionPolicy.read(context)
        if (!policy.automatic || policy.mask == 0 || typed.length !in 2..64) return
        val code = CommitRemainderPlanner.syllablesOf(typed) ?: return
        val target = org.fcitx.fcitx5.android.data.ranking.SyllableAligner.align(typed,chosen)
        if (!target.isAligned || code.size != target.syllables.size) return
        val ids = code.indices.mapNotNull { policy.direction(code[it],target.syllables[it]) }.distinct()
        if (ids.isEmpty()) return
        val p = context.getSharedPreferences(DIRECTIONS,Context.MODE_PRIVATE)
        val day = System.currentTimeMillis()/86400000L
        val edit = p.edit()
        for (id in ids) {
            val count = AdaptiveCorrection.effective(p.getInt("p$id",0),p.getLong("d$id",day),day)
            edit.putInt("p$id",minOf(count+1,5)).putLong("d$id",day)
        }
        edit.apply()
    }

    /** 整词变体组合上限：四音节 × 每节 3 选也只用前 24 种，避免长串输入放大开销。 */
    private const val MAX_COMBINATIONS = 24

    /**
     * [typedSyllable] 的模糊变体候选词，已按学习权重过滤；没有学过的模糊对返回空列表。
     */
    fun words(context: Context, typedSyllable: String, limit: Int = MAX_RESULTS): List<String> {
        if (typedSyllable.length < 2) return emptyList()
        val policy = CorrectionPolicy.read(context)
        if (policy.mask == 0) return emptyList()
        val pref = runCatching { FuzzyPreference.get(context) }.getOrNull() ?: return emptyList()
        val directions = context.getSharedPreferences(DIRECTIONS,Context.MODE_PRIVATE)
        val lexicon = runCatching { NineKeyLexicon.current() }.getOrNull() ?: return emptyList()
        return recall(typedSyllable, lexicon.full, limit) { typed, reading ->
            if (!policy.permits(typed,reading)) 0.0
            else if (!policy.automatic) 1.0
            else {
                val id = policy.direction(typed,reading)
                when {
                    id == null -> 0.0
                    directions.contains("p$id") || directions.contains("p${id xor 1}") ->
                        AdaptiveCorrection.effective(directions.getInt("p$id",0),directions.getLong("d$id",0),
                            System.currentTimeMillis()/86400000L) / 5.0
                    else -> runCatching { pref.weightFor(typed, reading) }.getOrDefault(0.0)
                }
            }
        }
    }

    /**
     * 纯函数内核：把 [typed] 按音节拆开、每个音节各扩展一个已学出的模糊变体，
     * 编码成数字键后用 [NineKeyFull.appendExact] 精确取词，再用读音二次校验。
     *
     * 与单音节版的区别是**允许整词变体**：`nihai → 厉害`（n/l）、`cengsi → 城市`（ch/c + s/sh），
     * 而旧实现把整串当一个音节，读音校验 `reading != variant` 必然不相等，整词模糊召回恒为空。
     */
    internal fun recall(
        typed: String,
        full: NineKeyFull,
        limit: Int = MAX_RESULTS,
        weightOf: (typedSyllable: String, readingSyllable: String) -> Double,
    ): List<String> {
        if (typed.length < 2) return emptyList()
        val readings = variantReadings(typed, weightOf)
        if (readings.isEmpty()) return emptyList()
        // t9-full 每个数字键内部按词频降序；跨键比较不了词频，于是用「键内名次」当代理：
        // 一个变体里排第 0 的词，通常比另一个变体里排第 5 的词更常用（cengsi 的三种读法里
        // 城市/曾是 都在各自键首，撑死 排第 3，靠这个名次把城市提到前 3）。
        val candidates = ArrayList<Pair<Int, String>>(12)
        val seen = HashSet<String>(12)
        for (reading in readings) {
            val digits = runCatching { NineKeyCandidateRules.encodeDigits(reading) }.getOrNull()
            if (digits.isNullOrEmpty()) continue
            val words = ArrayList<String>(8)
            val pinyins = ArrayList<String>(8)
            runCatching { full.appendExact(digits, words, pinyins, 8) }
            for (i in words.indices) {
                val stored = pinyins.getOrNull(i) ?: continue
                if (lettersOnly(stored) != lettersOnly(reading)) continue
                val word = words[i]
                if (word.isEmpty() || word.length > 3) continue
                if (seen.add(word)) candidates.add(i to word)
            }
        }
        if (candidates.isEmpty()) return emptyList()
        return candidates
            .sortedBy { (rank, _) -> rank }
            .map { (_, word) -> word }
            .distinct()
            .take(limit)
    }

    /**
     * [typed] 的整词模糊变体（每个变体只改一个音节），只保留学习权重达到 [MIN_WEIGHT] 的对。
     * 单音节输入（`chi`）的行为与旧实现一致；多音节输入（`nihai`）按音节逐个试。
     */
    internal fun variantReadings(
        typed: String,
        weightOf: (typedSyllable: String, readingSyllable: String) -> Double,
    ): List<String> {
        val syllables = runCatching { CommitRemainderPlanner.syllablesOf(typed) }.getOrNull()
        if (syllables.isNullOrEmpty()) return emptyList()
        // 每个音节的可选项：自身 + 已学出的模糊变体（一个音节最多一个声母变体 + 一个韵母变体）。
        val options = syllables.map { syllable ->
            val list = ArrayList<String>(3)
            list.add(syllable)
            for (candidate in rawVariants(syllable)) {
                if (candidate == syllable) continue
                val weight = runCatching { weightOf(syllable, candidate) }.getOrDefault(0.0)
                if (weight >= MIN_WEIGHT) list.add(candidate)
            }
            list
        }
        if (options.all { it.size == 1 }) return emptyList()
        // 组合爆炸护栏：四音节、每节 3 选也有 81 种，截断到 MAX_COMBINATIONS。
        val out = LinkedHashSet<String>()
        val builder = StringBuilder(typed.length)
        fun walk(index: Int) {
            if (out.size >= MAX_COMBINATIONS) return
            if (index == options.size) {
                val reading = builder.toString()
                if (reading != typed) out.add(reading)
                return
            }
            for (option in options[index]) {
                val mark = builder.length
                builder.append(option)
                walk(index + 1)
                builder.setLength(mark)
            }
        }
        walk(0)
        return out.toList()
    }

    private fun lettersOnly(pinyin: String): String =
        buildString(pinyin.length) { for (char in pinyin) if (char in 'a'..'z') append(char) }

    /** 规则变体：一个音节同时最多扩展出 1 个声母变体 + 1 个韵母变体。 */
    private fun rawVariants(typed: String): List<String> {
        val out = ArrayList<String>(3)
        when {
            typed.startsWith("zh") -> out.add("z" + typed.substring(2))
            typed.startsWith("z") -> out.add("zh" + typed.substring(1))
        }
        when {
            typed.startsWith("ch") -> out.add("c" + typed.substring(2))
            typed.startsWith("c") -> out.add("ch" + typed.substring(1))
        }
        when {
            typed.startsWith("sh") -> out.add("s" + typed.substring(2))
            typed.startsWith("s") -> out.add("sh" + typed.substring(1))
        }
        when {
            typed.startsWith("f") -> out.add("h" + typed.substring(1))
            typed.startsWith("h") -> out.add("f" + typed.substring(1))
            typed.startsWith("n") -> out.add("l" + typed.substring(1))
            typed.startsWith("l") -> out.add("n" + typed.substring(1))
        }
        if (typed.endsWith("ang")) out.add(typed.dropLast(3) + "an")
        else if (typed.endsWith("an")) out.add(typed + "g")
        if (typed.endsWith("eng")) out.add(typed.dropLast(3) + "en")
        else if (typed.endsWith("en")) out.add(typed + "g")
        if (typed.endsWith("ing")) out.add(typed.dropLast(3) + "in")
        else if (typed.endsWith("in")) out.add(typed + "g")
        return out.filter { it.length >= 2 && it != typed }
    }
}
