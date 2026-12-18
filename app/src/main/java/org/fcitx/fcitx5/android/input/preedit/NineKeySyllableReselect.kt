/*
 * Copyright (C) 2026 Fcitx5 for Android Contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package org.fcitx.fcitx5.android.input.preedit

/**
 * 九键「逐音节回选」的纯逻辑。
 *
 * 九键长句输入是这样分段的：一串数字被 DP 切成 N 段，用户逐段点候选把文字写进编辑框，
 * 每点一次 `publishLocalCandidates()` 都会用「还没消耗的数字」重算下一轮候选。问题在于：
 * 文字一旦上屏就退出了 preedit，用户发现第 2 段选错了，只能退格把后面几段全删掉重打。
 *
 * 这个对象负责算清楚「回到第 N 段」要做哪两件事：
 *
 *  1. 编辑器里第 N 段之后已经上屏的文字要删掉多少（[Result.dropCount]，按码点计，emoji 安全）；
 *  2. preedit 里要塞回哪些数字码（[Result.remainingDigits]），让下一轮候选从第 N 段重新开始。
 *
 * 它是纯 Kotlin：不碰 View、不碰 [NineKeyLocalCandidates]，单测可以直接构造分段表。
 * 真正的删除/回灌由键盘执行（`NineKeySentenceKeyboard`），这样这套推导规则可以在没有
 * 输入法服务的情况下被完整覆盖。
 */
internal object NineKeySyllableReselect {

    /** 分段上限，与 [org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates.MAX_DIGITS] 对齐。 */
    const val MAX_SECTIONS = 32

    /** 菜单文案前缀：「回到第 N 音节」，N 从 1 开始，与键盘上的分段编号一致。 */
    const val LABEL_PREFIX = "回到第"

    const val LABEL_SUFFIX = "音节"

    /** 已上屏的一段：这一段的数字码、选中的文字、候选序号。 */
    data class Section(
        val digits: String,
        val text: String,
        val chosen: Int = 0,
    ) {
        val isEmpty: Boolean get() = digits.isEmpty() && text.isEmpty()
    }

    /**
     * 一次回选的计算结果。
     *
     * @property targetSection 真正生效的目标段（越界时会被夹到合法范围）。
     * @property keptText 第 [targetSection] 段之前已经确定的文字，回选后它仍在编辑框里。
     * @property droppedText 需要从编辑框里删掉的文字（第 [targetSection] 段及之后）。
     * @property dropCount [droppedText] 的码点长度，传给 `deleteSurroundingTextInCodePoints`。
     * @property remainingDigits 第 [targetSection] 段及之后的数字码，回灌 preedit 用。
     * @property keptSections 回选后仍然「已上屏」的段数。
     * @property droppedSections 被退回 preedit 的段数。
     * @property degraded 是否降级（会话为空/只有一段/无数字可用），此时调用方应按普通删除处理。
     * @property reason 降级或裁剪的原因，日志与单测用。
     */
    data class Result(
        val targetSection: Int,
        val keptText: String,
        val droppedText: String,
        val dropCount: Int,
        val remainingDigits: String,
        val keptSections: Int,
        val droppedSections: Int,
        val degraded: Boolean,
        val reason: String,
    ) {
        /** 回选后是否还有数字可以重建 preedit。 */
        val hasRemainder: Boolean get() = remainingDigits.isNotEmpty()
    }

    /** 「回到第 N 音节」的菜单文案；[sectionIndex] 从 0 开始。 */
    fun label(sectionIndex: Int): String = "$LABEL_PREFIX${sectionIndex + 1}$LABEL_SUFFIX"

    /**
     * 把菜单文案解析回段下标；不是这条菜单的文案就返回 null，调用方按普通候选处理。
     * 只接受 1..[MAX_SECTIONS] 的数字，避免把用户自己上屏的「回到第3音节」当成命令。
     */
    fun targetOf(label: String): Int? {
        if (label.length <= LABEL_PREFIX.length + LABEL_SUFFIX.length) return null
        if (!label.startsWith(LABEL_PREFIX) || !label.endsWith(LABEL_SUFFIX)) return null
        val number = label.substring(LABEL_PREFIX.length, label.length - LABEL_SUFFIX.length)
        val index = number.toIntOrNull() ?: return null
        if (index !in 1..MAX_SECTIONS) return null
        return index - 1
    }

    /** 每一段是否值得放进「回到第 N 音节」菜单：至少要有两段才谈得上回选。 */
    fun menuTargets(sections: List<Section>): List<Int> {
        if (sections.size < 2) return emptyList()
        // 目标段 = 重新开始的那一段；第 1 段回选等于整句重打，和「全部删除」等价，仍保留。
        return (0 until sections.size).toList()
    }

    /**
     * 键盘侧的主入口：拿已上屏的分段表算回选，越界/空表/单段一律降级。
     *
     * 降级时 [Result.degraded] 为 true，[Result.reason] 说明原因，调用方应当退回普通删除
     * （长按退格的分级删除），绝不抛异常 —— 会话可能在长按期间被上屏/切输入框清掉。
     */
    fun reselect(sections: List<Section>, targetSection: Int): Result {
        val usable = sections.filterNot { it.isEmpty }.take(MAX_SECTIONS)
        if (usable.isEmpty()) {
            return degraded(targetSection, "no-sections")
        }
        if (usable.size == 1) {
            // 只有一段：没有「第 2 段」可选，回选就是整段重打，交给普通删除更符合直觉。
            return degraded(targetSection, "single-section")
        }
        val target = targetSection.coerceIn(0, usable.lastIndex)
        val reason = when {
            targetSection != target -> "clamped"
            usable.sumOf { it.digits.length } == 0 -> "no-digits"
            else -> "ok"
        }
        if (reason == "no-digits") {
            // 没有数字码就不可能重建 preedit（例如纯预测词），只能让调用方走删除。
            return degraded(target, "no-digits")
        }
        val kept = usable.subList(0, target)
        val dropped = usable.subList(target, usable.size)
        val keptText = kept.joinToString("") { it.text }
        val droppedText = dropped.joinToString("") { it.text }
        val remaining = buildString {
            dropped.forEach { append(it.digits) }
        }
        return Result(
            targetSection = target,
            keptText = keptText,
            droppedText = droppedText,
            dropCount = droppedText.codePointCount(),
            remainingDigits = remaining.take(MAX_DIGITS),
            keptSections = kept.size,
            droppedSections = dropped.size,
            degraded = false,
            reason = reason,
        )
    }

    /**
     * 与 [reselect] 等价、但按「数字码 + 每段选中的候选序号」给参数的形态：
     * `sections[i]` 是第 i 段的数字码，`chosen[i]` 是第 i 段选中的候选下标，
     * `wordsOf(i)` 给出第 i 段的候选表（拿不到时 keptText 会缺该段文字）。
     *
     * 这个形态给「只记录了数字与选中下标、没有保留文字」的调用方用；键盘自己走上面那个，
     * 因为它在提交时就把文字记下来了。
     */
    fun reselect(
        sections: List<String>,
        chosen: List<Int>,
        targetSection: Int,
        wordsOf: (sectionIndex: Int) -> List<String> = { emptyList() },
    ): Result {
        val mapped = sections.mapIndexed { index, digits ->
            val words = runCatching { wordsOf(index) }.getOrDefault(emptyList())
            val pick = chosen.getOrElse(index) { 0 }.coerceIn(0, (words.size - 1).coerceAtLeast(0))
            Section(digits = digits, text = words.getOrNull(pick).orEmpty(), chosen = pick)
        }
        return reselect(mapped, targetSection)
    }

    /** 第 [targetSection] 段及之后的数字码；越界返回空串。 */
    fun remainingDigits(sections: List<Section>, targetSection: Int): String {
        if (targetSection !in sections.indices) return ""
        return buildString {
            for (index in targetSection until sections.size) append(sections[index].digits)
        }.take(MAX_DIGITS)
    }

    /** 第 [targetSection] 段之前已经上屏的文字；越界返回空串。 */
    fun keptText(sections: List<Section>, targetSection: Int): String {
        if (targetSection !in sections.indices) return ""
        return sections.subList(0, targetSection).joinToString("") { it.text }
    }

    private fun degraded(targetSection: Int, reason: String) = Result(
        targetSection = targetSection.coerceAtLeast(0),
        keptText = "",
        droppedText = "",
        dropCount = 0,
        remainingDigits = "",
        keptSections = 0,
        droppedSections = 0,
        degraded = true,
        reason = reason,
    )

    /** 与引擎侧一致的数字上限，避免一段异常长的码把 preedit 撑爆。 */
    private const val MAX_DIGITS = 32

    /** 码点长度：汉字 1，emoji 1（而不是 UTF-16 的 2）。 */
    private fun String.codePointCount(): Int {
        var count = 0
        var index = 0
        while (index < length) {
            index += Character.charCount(codePointAt(index))
            count++
        }
        return count
    }
}
