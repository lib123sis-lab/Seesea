/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * B：九键候选条/展开窗共用的唯一候选池。
 *
 * 以前条上显示什么由 `NineKeyLocalCandidates.update(...)` 直接吃一份临时列表，展开窗再拿
 * `expandedExtra`，两次计算之间只要挑音/切分变了就会把上一轮的词留在屏上（截图里 `wuyu`
 * 出「徐徐 / 专题研讨」）。这里把一轮 publish 的结果打成不可变快照，并带 [stamp] 标明它是
 * 由哪一组输入算出来的；键盘侧只认 stamp 相同的快照，换一档输入就整池作废重算。
 */
internal data class NineKeyCandidatePool(
    /** 生成这一池的输入指纹，见 [NineKeyCandidatePoolStamp]. */
    val stamp: String,
    /** 候选条上的词（不含 emoji / 格式 chip / 分段 chip）。 */
    val words: List<String>,
    /** 整句 DP 出来的长句候选，已经并进 [words] 的前面。 */
    val sentences: List<String> = emptyList(),
    /** 本条没进条的词，留给展开窗的第二页。 */
    val otherWords: List<String> = emptyList(),
    /** emoji 简写，永远排在词之后。 */
    val emoji: List<String> = emptyList(),
    /** 日期/电话/金额这类格式 chip 的标签。 */
    val formatChips: List<String> = emptyList(),
    /** 「原样上屏：」兜底 chip 的标签。 */
    val literalLabel: String? = null,
    /** 逐段上屏的 chip 文案（与 [NineKeySegmentedCandidates.Chip.word] 一致）。 */
    val segmentChips: List<String> = emptyList(),
) {

    val isEmpty: Boolean
        get() = words.isEmpty() && segmentChips.isEmpty() && formatChips.isEmpty()

    /**
     * 条上真正要画的顺序：词 → emoji → 原样兜底 → 格式 chip，与 publish 时的拼接保持一致。
     * 分段 chip 单独走 [segmentChips]，由条自己决定插在哪。
     */
    fun stripWords(): List<String> {
        val out = ArrayList<String>(words.size + emoji.size + formatChips.size + 1)
        out.addAll(words)
        out.addAll(emoji)
        literalLabel?.let { out.add(it) }
        out.addAll(formatChips)
        return out
    }
}

/**
 * 单实例保存最近一轮候选池。键盘每个 View 自己持有一个；只要 [stamp] 不再匹配，[pool] 立即
 * 置空，后续 publish 必须整池重算，不允许拿上一轮的列表凑数。
 */
internal class NineKeyCandidatePoolStore {

    var pool: NineKeyCandidatePool? = null
        private set

    /** 当前池是否就是 [stamp] 这一轮算出来的。 */
    fun stampMatches(stamp: String): Boolean = pool?.stamp == stamp

    fun store(next: NineKeyCandidatePool) {
        pool = next
    }

    /** 输入变了：旧池作废（返回是否真的丢弃了东西，便于单测）。 */
    fun invalidate(): Boolean {
        val had = pool != null
        pool = null
        return had
    }
}

/**
 * 候选池的输入指纹。所有会改变一轮候选的输入都要进来：数字串、词库代数与表大小、选中/点选的
 * 切分与拼音、单选字母页、隐藏词集合、候选记忆 revision、整句 DP 的当前结果。
 *
 * 纯字符串拼接，不碰 Android，方便单测直接断言「哪一项变了 stamp 就变」。
 */
internal object NineKeyCandidatePoolStamp {

    fun of(
        buffer: String,
        generation: Int,
        indexSize: Int,
        fullSize: Int,
        selectedSegmentation: Int,
        selectedLetter: Int,
        pickedInitials: String?,
        pickedReading: String?,
        pickedSplit: String?,
        hiddenIdentity: Int,
        usageRevision: Long,
        dpBuffer: String?,
        dpSize: Int,
        dpStaleBuffer: String?,
    ): String = buildString(96) {
        append(buffer)
        append('#').append(generation)
        append('#').append(indexSize)
        append('#').append(fullSize)
        append('#').append(selectedSegmentation)
        append('#').append(selectedLetter)
        append('#').append(pickedInitials)
        append('#').append(pickedReading)
        append('#').append(pickedSplit)
        append('#').append(hiddenIdentity)
        append('#').append(usageRevision)
        append('#').append(dpBuffer)
        append('#').append(dpSize)
        append('#').append(dpStaleBuffer)
    }
}
