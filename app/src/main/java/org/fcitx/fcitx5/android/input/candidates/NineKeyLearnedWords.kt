/*
 * Copyright (C) 2026 Penguin IME contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package org.fcitx.fcitx5.android.input.candidates

/**
 * 清单 1「个人学习闭环」的缺失一路：26 键的候选池会从 [UserCandidateRanker] 捞出学过的词，
 * 九键只把学习加成叠在已有候选上，**学过的词本身从不进入候选池**。于是用户打 chenlong
 * 选过一次「陈隆」，再打 cl 时词库没有这个词、学习表里也没有词源，候选里永远看不到它。
 *
 * 这里只做「哪些学过的词需要补进本轮候选池」这一件纯计算，方便单测；真正的打分与排序仍走
 * [NineKeyRanking] 与 [NineKeyLearnedBoost]。
 */
internal object NineKeyLearnedWords {

    /** 一次最多补几个：学习词是高置信度结果，占满候选条会挤掉词库候选。 */
    const val MAX_INJECTED = 6

    /**
     * @param typed 当前数字串（为空时不补，否则等于把全部学习词倒进候选）
     * @param existing 本轮已经算出来的候选词
     * @param learned 学习表里与 [typed] 同码的词（调用方已按码过滤）
     */
    fun missing(typed: String, existing: Set<String>, learned: List<String>): List<String> {
        if (typed.isBlank()) return emptyList()
        return learned.asSequence()
            // 纯数字串不该冒出来：那是用户没打完的输入本身。
            .filter { it.isNotBlank() && it != typed }
            .filter { it !in existing }
            .distinct()
            .take(MAX_INJECTED)
            .toList()
    }
}
