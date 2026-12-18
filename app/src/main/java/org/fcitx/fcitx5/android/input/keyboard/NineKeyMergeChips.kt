/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmentMerge
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates

/**
 * E2 接线层：把 [NineKeySegmentMerge] 的合并结果包装成 [NineKeySegmentedCandidates.Chip]。
 *
 * 内核只负责「哪几段可以拼成一个更长的词」，不关心候选条。这里补上三件内核不该管的事：
 *
 * 1. **输入取自分段结果**：片段用 `plan.sections` 每段的首词，而不是已经拼好的整句 /
 *    `visibleWords`——否则会把「我想」+「吃饭」再拼一次，得到重复的长串。
 * 2. **必须走 Chip**：合并 chip 的 [NineKeySegmentedCandidates.Chip.consumedDigits] 只覆盖
 *    被合并的那两段数字，[NineKeySegmentedCandidates.Chip.remainingDigits] 是其后的数字。
 *    候选点击路径（`NineKeySentenceKeyboard.commitLocalCandidate`）先按 chip 解析，命中后
 *    只消费本窗口的数字并保留剩余串；如果当成普通文本候选上屏，会清空整个 composition。
 * 3. **只接「最前面」的窗口**：`resolve` 要求
 *    `consumedDigits.length + remainingDigits.length == buffer.length`，而点击语义又承诺
 *    「只消费本 chip 覆盖的数字」。从第 k 段（k > 0）开始的窗口要想满足这个等式，只能把
 *    第 0..k-1 段也标记为已消费，那些段的文本就被无声丢掉了。因此这里只接 start == 0 的
 *    窗口；每上屏一段后 publish 会用剩余数字重算 plan，下一个窗口自然成为新的首窗口。
 *
 * 纯 Kotlin，不持有 Android 状态，可 JVM 单测（见 `NineKeySegmentMergeWiringTest`）。
 */
internal object NineKeyMergeChips {

    /** 固定两段一窗；与内核默认值一致，也是 [NineKeySegmentMerge] 的推荐接法。 */
    const val WINDOW = 2

    /** 合并 chip 的来源标记，DebugBus 的 `CHIP_SOURCE_TAG` 会把它带到真机日志里。 */
    const val ORIGIN = "merge"

    /**
     * 生成最多一条合并 chip。
     *
     * @param plan 本次 publish 用的分段结果；为空、或 [NineKeySegmentedCandidates.Plan.digits]
     *   和 [buffer] 对不上（publish 与点击之间 buffer 变过）时直接放弃。
     * @param buffer 当前 composition 的数字串，必须与 plan 覆盖的串完全一致。
     * @param existing 已经会出现在候选条上的文本（分段候选 + 普通候选），用于查重。
     * @param limit 候选条总条数上限；合并候选优先级最低，放不下时整条丢弃。
     */
    fun build(
        plan: NineKeySegmentedCandidates.Plan?,
        buffer: String,
        existing: Collection<String>,
        limit: Int = NineKeyResultLimits.TierQuotas.TOTAL_MAX,
    ): List<NineKeySegmentedCandidates.Chip> {
        if (plan == null || plan.isEmpty) return emptyList()
        if (plan.digits != buffer) return emptyList()
        if (plan.sections.size < WINDOW) return emptyList()

        val leading = plan.sections.take(WINDOW)
        // 段首词拿不到（词表缺项）时整窗跳过，不拿次候选凑，避免拼出和 DP 首句不一致的串。
        val headWords = leading.map { it.words.firstOrNull()?.trim().orEmpty() }
        if (headWords.any { it.isEmpty() }) return emptyList()

        val pieces = leading.mapIndexed { index, section ->
            NineKeySegmentMerge.Piece(syllables = syllablesOf(section.reading), text = headWords[index])
        }
        // 用完整 plan 调内核：它的 originalTexts 去重会顺带和后面的段比较，行为更接近内核本意。
        val merged = NineKeySegmentMerge.mergePieces(pieces = pieces, window = WINDOW)
        val leadingText = headWords.joinToString("")
        val mergedPiece = merged.firstOrNull { it.text == leadingText } ?: return emptyList()

        // 与候选条上已有文本重复，或与任意原片段（不止首词）相同，都不追加。
        if (mergedPiece.text in existing) return emptyList()
        if (plan.sections.any { mergedPiece.text in it.words }) return emptyList()
        if (mergedPiece.text == plan.sentence) return emptyList()

        // 合并候选排最后：放不下就丢它，绝不挤掉已有候选。
        if (existing.size + 1 > limit) return emptyList()

        val consumed = plan.consumedUpTo(WINDOW - 1)
        val remaining = plan.remainingAfter(WINDOW - 1)
        // 双保险：chip 的消费语义依赖这两条不变量，算错宁可不接。
        if (consumed.isEmpty() || consumed + remaining != buffer) return emptyList()

        return listOf(
            NineKeySegmentedCandidates.Chip(
                word = mergedPiece.text,
                sectionIndex = 0,
                consumedDigits = consumed,
                remainingDigits = remaining,
                origin = ORIGIN,
            )
        )
    }

    private fun syllablesOf(reading: String): List<String> =
        reading.split(' ').filter { it.isNotBlank() }

    /**
     * 把合并 chip 的文本插进 [published]。`published` 的尾部固定是 [formatChipCount] 条格式
     * 候选，合并候选插在它们之前、其余候选之后：既不会顶掉首候选，也不会排到「日期/时间」
     * 这类格式候选后面（那些是收尾项）。
     *
     * @return 没有合并候选时原样返回 [published]，调用方不必额外判空。
     */
    fun insert(
        published: List<String>,
        formatChipCount: Int,
        chips: List<NineKeySegmentedCandidates.Chip>,
    ): List<String> {
        if (chips.isEmpty()) return published
        val safeFormatCount = formatChipCount.coerceIn(0, published.size)
        val insertAt = published.size - safeFormatCount
        return ArrayList<String>(published.size + chips.size).apply {
            addAll(published.subList(0, insertAt))
            chips.forEach { add(it.word) }
            addAll(published.subList(insertAt, published.size))
        }
    }
}
