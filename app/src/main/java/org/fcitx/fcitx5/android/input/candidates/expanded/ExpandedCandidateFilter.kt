/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

/**
 * Remembers the word the user just committed so the expanded list can drop whole-run entries.
 *
 * 26 键长拼音的展开列表原本把「整串」词（`候选输出`）和「剩余段」词（`输出`）混在一起；用户
 * 只想要剩余拼音的候选。提交过的词（`候选`）记在这里，分页源把包含它的更长词过滤掉。
 */
internal object ExpandedCandidateFilter {

    @Volatile
    var committedWord: String = ""
        private set

    fun remember(word: String) {
        committedWord = if (word.any { it in '\u4e00'..'\u9fff' }) word else ""
    }

    fun clear() {
        committedWord = ""
    }

    fun shouldHide(text: String): Boolean {
        val word = committedWord
        return word.isNotEmpty() && text.length > word.length && text.contains(word)
    }
}
