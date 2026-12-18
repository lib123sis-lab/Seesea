/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyExpandedExtras
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits

internal fun nineKeyBucketExtras(existing: List<String>, exact: NineKeyLocalCandidates.ExactReadingExtra?): List<String> {
    val code = NineKeyLocalCandidates.code() ?: ""
    if (code.isEmpty()) return emptyList()
    // 缺陷：3 位及以上原来直接 return，展开窗只有候选条那一屏。键盘其实已经把深前缀词算好
    // 放在 expandedTexts()（发布时 otherWords + 去抖后的 48 前缀 + 24 索引），这里只要接过来，
    // 不需要再扫 150k 词库（曾造成 35150ms 卡顿）。
    val bucket = ArrayList<String>(48)
    if (code.length <= 2) {
        NineKeyLexicon.current()?.let { lexicon ->
            bucket += NineKeyCandidateRules.indexBucketWords(lexicon.index, code, 40)
            val words = ArrayList<String>(8)
            val pinyins = ArrayList<String>(8)
            lexicon.full.appendExact(code, words, pinyins, 8)
            bucket += words
        }
    }
    // 标点/表情分层：展开窗是网格，英文原词与表情夹在中文词中间很干扰扫读，
    // 只把**新增的**格式候选稳定移到末尾；[existing] 是候选条那一屏的镜像，必须原样保留，
    // 否则条上排在前面的英文 EXACT 词会在展开窗里跑到最后，两处首屏对不上。
    return NineKeyExpandedExtras.merge(
        existing = existing,
        code = code,
        expanded = NineKeyResultLimits.formatsLast(
            exact?.takeIf { it.code == code }?.words.orEmpty() + NineKeyLocalCandidates.expandedTexts() + bucket
        ),
        isHidden = HiddenCandidates::isHidden,
    )
}
