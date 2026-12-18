/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

/**
 * M-32：展开窗左列底部的「单字」只过滤主候选网格，不改变引擎组合、分段焦点或左列内容。
 *
 * 判定按 Unicode 码点计数：`你`/`好`/`😊` 是一个字，`你好` 与 ZWJ 组合 emoji 不是。
 * 这样既不会把代理对（surrogate pair）截成半个字符，也不会用 `String.length` 误判。
 */
internal object ExpandedSingleCharFilter {

    fun isSingleChar(text: String): Boolean {
        val value = text.trim()
        if (value.isEmpty()) return false
        var index = 0
        var count = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            index += Character.charCount(codePoint)
            count++
            if (count > 1) return false
        }
        return count == 1
    }

    /**
     * 保持文本与原始索引一一对应，供 [CandidateGrid] / StripCandidateListAdapter 使用。
     */
    fun apply(
        texts: List<String>,
        indices: List<Int>,
    ): Pair<List<String>, List<Int>> {
        if (texts.isEmpty()) return emptyList<String>() to emptyList()
        val filteredTexts = ArrayList<String>(texts.size)
        val filteredIndices = ArrayList<Int>(texts.size)
        texts.forEachIndexed { position, text ->
            val original = indices.getOrNull(position) ?: return@forEachIndexed
            if (isSingleChar(text)) {
                filteredTexts += text
                filteredIndices += original
            }
        }
        return filteredTexts to filteredIndices
    }
}
