/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 清单 G78：候选条上的「同前缀变异体」折叠。
 *
 * 同一串拼音常常产出一组只差一个字的近义长句（`遮山镇快乐 / 遮山镇快了`）。它们同源、同前缀、
 * 在条上并排占位，把真正不同的候选挤到后面。这里把「长度相同且差异字符数 ≤ 1」的候选视为
 * 同一变体族，每族默认只保留**第一个**（保持原顺序）；[maxVariants] 可放宽到每族留前 N 条。
 *
 * 本对象只做纯文本分组，不关心候选来自词库还是引擎；调用方决定折叠哪一条路径
 * （候选条路径折叠，展开窗仍展示全部）。
 */
object CandidateVariantCollapse {

    /**
     * 只在「长候选」之间折叠。1–3 字的短候选（单字 `是/时/事`、双字 `不能/不猛`）是用户真正要挑的
     * 不同词，不是同源变异体，折叠它们等于把候选删掉。
     */
    const val MIN_LENGTH = 4

    // Distinct dictionary phrases can share the same mixed spelling and differ by
    // just one character. Protect the bounded front group before collapsing guesses.
    internal fun attested(items: List<String>, code: String, index: CommonReadings): Set<String> {
        val keep = items.filterTo(HashSet()) { it.length == code.length && index.initialsOf(it, code) != null }
        if (code.length in 7..40) {
            for (i in 0 until minOf(4, items.size)) {
                val word = items[i]
                if (word.length in MIN_LENGTH until code.length && index.previewSpelling(word, code) != null)
                    keep.add(word)
            }
        }
        return keep
    }

    /**
     * @param items 候选文本，顺序即优先级（最强在前）
     * @param maxVariants 每个变体族最多保留的条数，至少为 1
     * @return 折叠后的候选，保持 [items] 中的相对顺序；空表和单条原样返回
     */
    fun collapse(items: List<String>, maxVariants: Int = 1, attested: Set<String> = emptySet()): List<String> {
        if (items.size <= 1) return items
        val keepPerFamily = maxVariants.coerceAtLeast(1)

        // 只有等长且够长的候选才可能只差一个字；按长度分桶，避免 O(n²) 的全量比较。
        val points = items.map { codePointsOf(it) }
        val parent = IntArray(items.size) { it }
        val byLength = HashMap<Int, MutableList<Int>>()
        for (i in points.indices) {
            if (points[i].size < MIN_LENGTH) continue
            val sameLength = byLength.getOrPut(points[i].size) { ArrayList() }
            for (j in sameLength) {
                if (differsByAtMostOne(points[i], points[j])) union(parent, i, j)
            }
            sameLength += i
        }

        // 每个族的根是最小下标（见 [union]），因此按原顺序计数即「每族保留前 N 条」。
        val keptPerFamily = HashMap<Int, Int>()
        val out = ArrayList<String>(items.size)
        for (i in items.indices) {
            val root = find(parent, i)
            val kept = keptPerFamily.getOrDefault(root, 0)
            // Two independent dictionary phrases can differ by one character
            // (等会儿见 / 待会儿见). Only collapse speculative variants.
            if (kept < keepPerFamily || items[i] in attested) {
                out += items[i]
                keptPerFamily[root] = kept + 1
            }
        }
        return out
    }

    private fun find(parent: IntArray, index: Int): Int {
        var root = index
        while (parent[root] != root) root = parent[root]
        var cursor = index
        while (parent[cursor] != cursor) {
            val next = parent[cursor]
            parent[cursor] = root
            cursor = next
        }
        return root
    }

    /** 合并时总是让较小下标当根，保证族的根就是该族第一条候选的位置。 */
    private fun union(parent: IntArray, a: Int, b: Int) {
        val rootA = find(parent, a)
        val rootB = find(parent, b)
        if (rootA == rootB) return
        if (rootA < rootB) parent[rootB] = rootA else parent[rootA] = rootB
    }

    /** 按码点拆字，避免把代理对（emoji）算成两个差异字符。 */
    private fun codePointsOf(text: String): IntArray {
        val out = IntArray(text.length)
        var count = 0
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            out[count++] = codePoint
            index += Character.charCount(codePoint)
        }
        return out.copyOf(count)
    }

    private fun differsByAtMostOne(a: IntArray, b: IntArray): Boolean {
        if (a.size != b.size) return false
        var differences = 0
        for (i in a.indices) {
            if (a[i] != b[i]) {
                differences++
                if (differences > 1) return false
            }
        }
        return true
    }
}
