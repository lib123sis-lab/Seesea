/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon

/**
 * 26 键补充候选：把九键的本地词表当「补充词源」用。
 *
 * 26 键的候选来自 libime 的 `sc.dict` + 语言模型，词量比九键表（约 52 万词）小得多，而且两套
 * 数据不同源，所以同一个词可能在九键有、在 26 键没有（用户的「26 键也缺词」）。这里把 26 键
 * 的拼音串换算成九键数字键，在小词表里查一遍，只**追加**在引擎候选之后，用来补齐单字和常用词。
 *
 * 只在引擎几乎没有候选（[shouldQuery]）时才查，避免把「tian」这种正常拼音的无关同键词塞进
 * 候选栏；结果去重，最多 [MAX_WORDS] 条。
 */
internal object PinyinSupplement {

    const val MAX_WORDS = 6

    /** 只在引擎候选稀少时补位，且 preedit 必须是纯小写字母。 */
    fun shouldQuery(preedit: String, engineCandidates: Int): Boolean =
        engineCandidates <= 2 && preedit.length >= 2 &&
            preedit.all { it in 'a'..'z' }

    /**
     * 查九键本地表的补充候选：先按完整拼音键取精确桶，再用 all 表做前缀扫描（覆盖长词）。
     * 返回去重后的词，最多 [max] 条；词表未加载时返回空。
     */
    fun words(preedit: String, max: Int = MAX_WORDS): List<String> {
        if (preedit.length < 2 || max <= 0) return emptyList()
        val digits = NineKeyCandidateRules.encodeDigits(preedit)
        if (digits.length < 2) return emptyList()
        val snapshot = NineKeyLexicon.current() ?: return emptyList()
        val sink = ArrayList<String>(max * 4)
        runCatching { snapshot.index.appendWords(digits, sink, max * 2) }
        runCatching { snapshot.full.appendPrefix(digits, sink, null, max * 2) }
        runCatching { snapshot.all.appendPrefix(digits, sink, max * 2) }
        if (sink.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>(max)
        for (word in sink) {
            if (out.size >= max) break
            if (word.isBlank()) continue
            out.add(word)
        }
        return out.toList()
    }
}
