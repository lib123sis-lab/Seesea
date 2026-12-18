/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import org.fcitx.fcitx5.android.data.lexicon.SystemPhraseDefaults

/**
 * Emoji shorthand table (`assets/ninekey/t9-emoji.tsv`, digits<TAB>emoji). Emoji are appended
 * after the Chinese candidates, never displacing them; 75 ("sk") → 🤔.
 */
internal class NineKeyEmoji private constructor(
    private val table: Map<String, List<String>>,
    private val aliases: Map<String, List<String>> = emptyMap(),
) {

    companion object {
        val EMPTY = NineKeyEmoji(emptyMap())

        private const val ASSET = "ninekey/t9-emoji.tsv"

        /**
         * 两字母系统短语（`xs` → 🤣、`xk` → 😂）在九键里也要能出表情。
         *
         * `t9-emoji.tsv` 的键是 `75`（sk → 🤔）这种手写数字码，而 `xs`/`xk` 是内置短语表
         * （`SystemPhraseDefaults`）里的两字母缩写。这里把内置表情短语按九键编码补成别名，
         * 表和缩写都来自既有常量，不复制数据。
         */
        private val BUILTIN_ALIASES: Map<String, List<String>> by lazy {
            val out = LinkedHashMap<String, MutableList<String>>()
            for (phrase in SystemPhraseDefaults.EmojiAbbreviations) {
                val digits = NineKeyCandidateRules.encodeDigits(phrase.key)
                if (digits.isEmpty()) continue
                out.getOrPut(digits) { ArrayList(1) }.add(phrase.value)
            }
            out
        }

        @Volatile
        private var instance: NineKeyEmoji? = null

        fun current(): NineKeyEmoji? = instance

        fun load(context: Context): NineKeyEmoji {
            instance?.let { return it }
            val table = LinkedHashMap<String, MutableList<String>>()
            runCatching {
                context.assets.open(ASSET).bufferedReader().useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.trim()
                        if (line.isEmpty()) return@forEach
                        val tab = line.indexOf('\t')
                        if (tab <= 0) return@forEach
                        val digits = line.substring(0, tab)
                        val emoji = line.substring(tab + 1).trim()
                        if (digits.isEmpty() || emoji.isEmpty()) return@forEach
                        table.getOrPut(digits) { ArrayList() }.add(emoji)
                    }
                }
            }
            val loaded = if (table.isEmpty()) NineKeyEmoji(emptyMap(), BUILTIN_ALIASES) else NineKeyEmoji(table, BUILTIN_ALIASES)
            instance = loaded
            return loaded
        }

        fun forTests(table: Map<String, List<String>>): NineKeyEmoji = NineKeyEmoji(table)

        /** 只带内置表情别名（`xs`→97、`xk`→95）的实例，供单测验证不依赖资产的路径。 */
        fun forBuiltinAliasTests(): NineKeyEmoji = NineKeyEmoji(emptyMap(), BUILTIN_ALIASES)

        fun clearForTests() {
            instance = null
        }

        private const val SHORT_ABBREVIATION_DIGITS = 2

    /**
     * 固定白名单里那三个缩写的「字面字母」。九键把 xs 和 zp、wq 按成同一串 97，
     * 想还原用户到底按了什么只能靠这条已知表；不在表里的串没有可信答案，返回 null，
     * 左栏就只显示 DP 推出的读音。
     */
    private val LITERAL_LETTERS = mapOf("97" to "xs", "95" to "xk", "75" to "sk")

    /** 左栏「按下的键」那一行：命中固定白名单时给出字面字母，否则 null。 */
    fun literalLetters(digits: String): String? =
        if (digits.length == SHORT_ABBREVIATION_DIGITS) LITERAL_LETTERS[digits] else null

        /**
         * D-03 的两字母缩写白名单。
         *
         * `97`(xs)→🤣、`95`(xk)→😂 来自内置短语表；`75`(sk/sikao)→🤔 是用户点名要进第 2 槽的
         * 思考表情，它只有 `t9-emoji.tsv` 的资产条目（`75<TAB>🤔`），没有内置短语，所以查表顺序
         * 是「内置别名优先，其次资产表」。
         *
         * 白名单是**显式列举**，不是「所有两位码」：中文候选里两位码极多，不能一律插表情。
         */
        private val PINNED_ABBREVIATION_CODES = setOf("97", "95", "75")
    }

    /**
     * D-03「两字母表情缩写走独立白名单第 2 槽」。
     *
     * 白名单见 [PINNED_ABBREVIATION_CODES]：`xs`(97)→🤣、`xk`(95)→😂 来自内置短语表，
     * `sk`(75)→🤔 来自 `t9-emoji.tsv`。过去它们只能靠 [append] 挂在候选条尾部，用户敲完
     * `xs`/`sk` 得滑到末尾才看得见，这里固定到第 2 槽。全局缩写门槛
     * （`MIN_ABBREVIATION_LENGTH`）和 [append] 的尾部追加行为都不受影响，
     * 所以不会凭空冒出白名单之外的两字母表情。
     *
     * @return 命中的表情；数字串不是两位、不在白名单、或资产未加载导致查不到时返回 null。
     */
    fun shortAbbreviationEmoji(digits: String): String? {
        if (digits.length != SHORT_ABBREVIATION_DIGITS) return null
        if (digits !in PINNED_ABBREVIATION_CODES) return null
        return aliases[digits]?.firstOrNull() ?: table[digits]?.firstOrNull()
    }

    /**
     * 把 [shortAbbreviationEmoji] 命中的表情钉到第 2 槽（下标 1）。
     *
     * 候选不足两个时只能追加到末尾——「第 2 槽」在只有一条候选时等于第 2 条；
     * 已经在列表里（上一轮已钉过）时原样返回同一个实例。
     */
    fun pinSecondSlot(words: List<String>, digits: String): List<String> {
        val emoji = shortAbbreviationEmoji(digits) ?: return words
        if (words.any { it == emoji }) return words
        if (words.size <= 1) return words + emoji
        val out = ArrayList<String>(words.size + 1)
        out.add(words[0])
        out.add(emoji)
        out.addAll(words.subList(1, words.size))
        return out
    }

    fun append(digits: String, into: MutableList<String>, max: Int = 2): Int {
        val entries = table[digits] ?: aliases[digits] ?: return 0
        var added = 0
        for (emoji in entries) {
            if (added >= max) break
            into.add(emoji)
            added++
        }
        return added
    }
}
