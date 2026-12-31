/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.lexicon

import android.content.Context

/**
 * 一.1 26 键简拼索引。
 *
 * 数据是 `pinyin/abbrev-letters.tsv`（`缩写<TAB>词<TAB>分数`，约 5000 行），九键与 26 键共用
 * 同一份词表；此前只有九键的 `t9-abbrev.tsv` 被引用，26 键完全没有简拼候选。这里把 asset 懒
 * 加载成「小写首字母串 → 按分数降序的词」只读表，供 [org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent]
 * 在引擎候选之后追加。
 *
 * 设计约束：
 * - 查询是纯内存 O(1) 哈希查找，不进入 IME 热路径的 IO；
 * - [load] 只读一次，读失败按空表处理，后续按键不会反复重试；
 * - 26 键在 preedit 为 2–6 个纯字母且引擎候选不足时查询，也会检查较长的纯声母输入；
 * - 查询只做整串匹配，不改变 preedit。
 */
internal object PinyinAbbrevIndex {

    /** 与九键 `t9-abbrev.tsv` 同源的 26 键简拼表。 */
    const val ASSET_PATH = "pinyin/abbrev-letters.tsv"

    /** 一.1：每个缩写最多 8 条，避免同一条简拼刷满候选栏。 */
    const val MAX_CANDIDATES = 8

    /** 26 键简拼的输入长度区间：1 个字母太容易误触发，超过 6 个字母是全拼而不是缩写。 */
    const val MIN_LETTERS = 2
    const val MAX_LETTERS = 6

    /** 引擎候选达到这个数量即视为“够用”，不再追加简拼。 */
    const val ENGINE_ENOUGH = 8

    data class Entry(val word: String, val score: Float)

    private val lock = Any()

    @Volatile
    private var table: Map<String, List<Entry>>? = null

    @Volatile private var mixed: MixedReadingIndex? = null

    internal fun provisionalPhrases(
        code: String, spelled: ((String) -> List<String>)? = null,
        frequency: (String) -> Int = { 0 },
    ): List<String> {
        // The abbreviation table is published last. Until then a competing
        // abbreviation may still be missing from the local view.
        val installed = table ?: return emptyList()
        val entries = installed[code].orEmpty()
        if (entries.size > 1 && (!entries.first().score.isFinite() || entries[0].score <= entries[1].score))
            return emptyList()
        val readings = mixed ?: return emptyList()
        return readings.preview(code, entries.take(3).map { it.word }.distinct()).ifEmpty {
            if (entries.isNotEmpty() || spelled == null) emptyList() else readings.supportedPreview(code, spelled, frequency)
        }
    }
    internal fun exactPhrase(code: String) = mixed?.exact(code)

    internal fun dailyMatches(code: String, correct: Boolean) = mixed?.lookup(code,correct).orEmpty()

    fun isLoaded(): Boolean = table != null

    /**
     * 26 键简拼的输入门槛：2–6 个纯字母，大小写不敏感。
     * 纯函数，单测直接覆盖，不依赖 asset 是否已加载。
     */
    fun isEligible(preedit: String): Boolean {
        val text = preedit.trim()
        return text.length in MIN_LETTERS..MAX_LETTERS &&
                text.all { it in 'a'..'z' || it in 'A'..'Z' }
    }

    /** Longer strings of initials can have a full engine page of partial matches. */
    fun shouldQuery(preedit: String, engineCandidates: Int): Boolean {
        val code = preedit.trim()
        if (!isEligible(code)) return false
        return engineCandidates < ENGINE_ENOUGH || isLongInitialism(code)
    }

    private fun isLongInitialism(code: String): Boolean =
        code.length in 5..MAX_LETTERS && code.none { it.lowercaseChar() in "aeiouv" }

    /**
     * 按小写字母串精确匹配，按分数降序返回前 [max] 条 `(词, 分数)`。
     * 索引未加载、输入不合格或词表里没有该缩写时返回空列表；不会做前缀/模糊匹配。
     */
    fun candidates(letters: String, max: Int = MAX_CANDIDATES): List<Pair<String, Float>> {
        if (max <= 0) return emptyList()
        val key = letters.trim().lowercase()
        if (!isEligible(key)) return emptyList()
        val entries = table?.get(key) ?: return emptyList()
        // 先过一遍伪字护栏再截断：不能先 take(max) 再过滤，否则排在前面的伪字会把
        // 后面合法的短词挤出候选条。
        return entries.asSequence()
            .filter { keepsWord(key, it.word) }
            .take(max)
            .map { it.word to it.score }
            .toList()
    }

    /**
     * 缩写命中的词，字数不能超过缩写字母数。
     *
     * 为什么不用「全拼表逐词校验读音」：`abbrev-letters.tsv` 本身就是从全拼表生成的，剩下的
     * 缺陷只有「词比缩写更长」这一类伪字——`bsh` 命中六字词「不是很理解啊」就是典型。可用于
     * 逐词校验的全拼列在九键管线的 `NineKeyFull` 里，需要读 asset 才能用，26 键的按键路径上
     * 不能插一次 IO；因此这里采用与 `NineKeyDpSegmenter`/FUN-1 一致的「字数 ≤ 字母数」护栏，
     * 纯内存、无分配，把长词伪字挡在候选条之外，同时保留 `zgdx → 中国电信` 这类等长命中。
     */
    internal fun keepsWord(letters: String, word: String): Boolean = word.length <= letters.length

    /**
     * 懒加载 asset。重复调用直接返回；并发调用由 [lock] 串行化。
     * 读取失败时安装空表，避免每次按键都重试 IO。
     */
    fun load(context: Context) {
        if (table != null) return
        synchronized(lock) {
            if (table != null) return
            val original = runCatching {
                context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).useLines(::parse)
            }.getOrElse { emptyMap() }
            table = runCatching {
                val daily = SeeseaLexicon.load(context).rows
                mixed = MixedReadingIndex(daily.asSequence())
                withDailyPhrases(original, daily.asSequence())
            }.getOrDefault(original)
        }
    }

    /** Derive whole-phrase initials from the existing verified word and reading pairs. */
    internal fun withDailyPhrases(
        original: Map<String, List<Entry>>,
        rows: Sequence<String>,
    ): Map<String, List<Entry>> {
        val index = original.toMutableMap()
        for (row in rows) {
            val columns = row.split('\t', limit = 5)
            if (columns.size < 2) continue
            val word = columns[0]
            val verified = columns.getOrNull(3)?.split(',')?.contains("verified-vocabulary") == true
            val minimum = if (verified) MIN_LETTERS else 5
            if (word.length !in minimum..MAX_LETTERS || word.any { it !in '\u4e00'..'\u9fff' }) continue
            val syllables = columns[1].split('\'')
            if (syllables.size != word.length ||
                syllables.any { it.isEmpty() || it.any { letter -> letter !in 'a'..'z' } }
            ) continue
            val code = syllables.joinToString("") { it.first().toString() }
            if (!isLongInitialism(code) && !(verified && code.length <= 4 && code.none { it in "aeiouv" })) continue
            val existing = index[code].orEmpty()
            if (existing.none { it.word == word }) index[code] = existing + Entry(word, 1f)
        }
        return index
    }

    /**
     * 解析 TSV 行（`缩写<TAB>词<TAB>分数`）。空行、字段不足或分数不是数字的行被跳过；
     * 同一缩写出现多次时保留全部并按分数降序排列。纯函数，单测直接喂行。
     */
    fun parse(lines: Sequence<String>): Map<String, List<Entry>> {
        val grouped = HashMap<String, MutableList<Entry>>(5500)
        for (line in lines) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val letters = parts[0].trim().lowercase()
            val word = parts[1].trim()
            val score = parts[2].trim().toFloatOrNull() ?: continue
            if (letters.isEmpty() || word.isEmpty()) continue
            grouped.getOrPut(letters) { ArrayList(2) }.add(Entry(word, score))
        }
        return grouped.mapValues { (_, entries) ->
            entries.sortedWith(
                compareByDescending<Entry> { it.score }.thenBy { it.word }
            )
        }
    }

    /**
     * 应用启动入口（幂等、线程安全）：等价于 [load]，但名字与 [install] 一致，方便在
     * `FcitxApplication.onCreate` 里预热点。建议调用时机：进程启动、IME 首次可见之前，
     * 在后台线程调用；不要在每次按键时调用（重复调用虽然安全但没有收益）。
     */
    fun install(context: Context) = load(context)

    /**
     * 感知注入入口：单例由 [load] 填充；单测/其他词表可以安装自己的只读表。
     * 安装后索引立即可查，[clear] 可释放。
     */
    fun install(entries: Map<String, List<Entry>>) {
        synchronized(lock) {
            mixed = null
            table = entries.mapValues { (_, list) ->
                list.sortedWith(compareByDescending<Entry> { it.score }.thenBy { it.word })
            }
        }
    }

    /** 可关闭：释放索引，下一次 [load] 会重新读取 asset。 */
    fun clear() {
        synchronized(lock) { mixed = null; table = null }
    }
}
