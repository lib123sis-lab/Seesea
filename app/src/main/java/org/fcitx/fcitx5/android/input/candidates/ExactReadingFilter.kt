/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 26 键「同音节」过滤：输入 `he` 时引擎会把以 he 开头的多音节词（盒马、和鸣）也当成候选，
 * 候选条里就会挤满二字/三字词，真正的单音节字（和、河、喝）反而被压到后面。
 *
 * 这里按候选自身读音与输入串比对：只保留读音与输入完全一致的候选；一条都没有时退回原列表，
 * 避免半截拼音（`houx`）时清空候选条。
 */
internal object ExactReadingFilter {

    /** How many exact matches we require before dropping the rest (1 is enough to avoid churn). */
    private const val MIN_EXACT = 1

    fun apply(
        texts: List<String>,
        preedit: String,
        pinyinOf: (String) -> String? = RemainderCandidateFilter::pinyinOf,
    ): List<String> {
        val query = RemainderCandidateFilter.normalize(preedit)
        if (query.isEmpty()) return texts
        val exact = ArrayList<String>(texts.size)
        for (text in texts) {
            val pinyin = pinyinOf(text) ?: continue
            if (pinyin == query) exact += text
        }
        return if (exact.size >= MIN_EXACT) exact else texts
    }
}
