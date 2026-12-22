/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.sentence

import org.fcitx.fcitx5.android.data.lm.*

import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables

/**
 * 拼音 lattice 的音节切分部分（26 键）。
 *
 * `xian` 既可以是 `xi'an`，也可以是 `xian`；`nihao` 只有 `ni'hao` 一种，但长串往往真的存在
 * 多种合法切分。整句解码此前只用 [CandidateSyllableText] 的一种切分，等于把 lattice 砍成了
 * 一条路径。这里把一段字母枚举成若干条音节序列（按音节长度优先、最多 [MAX_PATHS] 条），交给
 * [SentenceCandidates] 逐条解码，再按句子分数合并——这就是「音节 lattice + beam」里 lattice
 * 的那一半。
 *
 * 实现是纯 DP 枚举，不依赖词表：音节全集来自 [NineKeySyllables]（构建期从 pinyin 清单生成），
 * 所以离线单测可以直接喂小表。
 */
internal object PinyinLattice {

    /** How many alternative segmentations one run may produce. */
    const val MAX_PATHS = 4

    /** Longest syllable spelling we ever probe (`zhuang` = 6). */
    private const val MAX_SYLLABLE_LETTERS = 6

    /**
     * Returns up to [MAX_PATHS] distinct segmentations of [letters], longest syllables first.
     * Each path is a `List<String>` of syllable spellings whose concatenation equals [letters].
     * A run that cannot be fully segmented returns an empty list (callers keep their primary path).
     */
    fun segmentations(letters: String, syllables: NineKeySyllables?): List<List<String>> {
        val cuts = BooleanArray(letters.length + 1)
        val text = buildString {
            for (ch in letters) when (val lower = ch.lowercaseChar()) {
                in 'a'..'z' -> append(lower)
                '\'', '’' -> cuts[length] = true
            }
        }
        if (text.length < 2 || syllables == null) return emptyList()
        val spellings = syllableSpellings(syllables)
        if (spellings.isEmpty()) return emptyList()
        val byFirst = spellings.groupBy { it.first() }
        val out = ArrayList<List<String>>(MAX_PATHS)
        val path = ArrayList<String>(text.length)
        // Prune impossible suffixes before the path limit. Never cross an explicit apostrophe.
        val edges = Array(text.length) { emptyList<String>() }
        var boundary = text.length
        for (i in text.indices.reversed()) {
            edges[i] = byFirst[text[i]].orEmpty().filter { spelling ->
                val end = i + spelling.length
                end <= boundary && (end == text.length || edges[end].isNotEmpty()) &&
                    text.startsWith(spelling, i)
            }
            if (cuts[i]) boundary = i
        }
        dfs(edges, 0, path, out)
        return out
    }

    private fun dfs(
        edges: Array<List<String>>,
        position: Int,
        path: MutableList<String>,
        out: MutableList<List<String>>,
    ) {
        if (out.size >= MAX_PATHS) return
        if (position == edges.size) {
            if (path.isNotEmpty()) out += path.toList()
            return
        }
        for (spelling in edges[position]) {
            if (out.size >= MAX_PATHS) return
            path += spelling
            dfs(edges, position + spelling.length, path, out)
            path.removeAt(path.lastIndex)
        }
    }

    /** Distinct syllable spellings, longest first so the greedy branch prefers `xian` over `xi`. */
    private fun syllableSpellings(syllables: NineKeySyllables): List<String> {
        val seen = LinkedHashSet<String>()
        for (code in syllables.codes()) {
            for (entry in syllables.entries(code)) {
                val spelling = entry.syllable.lowercase()
                if (spelling.length !in 1..MAX_SYLLABLE_LETTERS) continue
                if (spelling.any { it !in 'a'..'z' }) continue
                seen += spelling
            }
        }
        return seen.sortedByDescending { it.length }
    }

    /**
     * Whole-letter segmentation used as the primary path by callers that only have letters
     * (no apostrophes): the longest-syllable-first DFS from [segmentations], first path only.
     */
    fun primary(letters: String, syllables: NineKeySyllables?): List<String> =
        segmentations(letters, syllables).firstOrNull().orEmpty()
}
