/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.CommonPhrases as RankingCommonPhrases

/**
 * 九键候选的「常用短语」提升：和 26 键共用 `assets/ranking/common-phrases.tsv` 的语义。
 *
 * 26 键把整表短语直接注入候选条（`HorizontalCandidateComponent` 的 `CommonPhrases.lookup`），
 * 九键此前完全没用这张表，于是 `xihuan` 只有 异环/紫幻/习惯，`喜欢` 排在第四；`wuyu` 的
 * 无语同理。这里提供只读判定，由 [NineKeyRanking] 在排序阶段给命中词一个倍率，
 * 不复制解析逻辑、不改 26 键行为。
 *
 * 表由 [CommonPhrases.load]（26 键预热）或 `NineKeyLexicon.prewarm`（九键预热）载入一次；
 * 未载入时 [contains] 恒为 false，排序退化为原来的顺序。
 */
internal object NineKeyPhraseBoost {

    /** 该词是否是 `ranking/common-phrases.tsv` 里的常用短语。 */
    fun contains(word: String): Boolean {
        if (word.isEmpty()) return false
        return runCatching { RankingCommonPhrases.contains(word) }.getOrDefault(false)
    }
}
