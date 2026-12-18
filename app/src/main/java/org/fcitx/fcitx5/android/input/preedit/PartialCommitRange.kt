/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.preedit

/**
 * 部分提交（partial commit）时，决定 `InputConnection.commitText` 应该从哪里开始替换。
 *
 * 背景（v0.5.8 真机反馈「打陈隆只出隆」）：
 * 1. 第一个词上屏时 [org.fcitx.fcitx5.android.input.FcitxInputMethodService.seatRemainder] 把剩下的
 *    拼音（如 `long`）重新写成 composing span，区间是 `[start + payload.length, …)`；
 * 2. 引擎随后重打字母（`resyncEngineRemainder`），libime 再发一次 preedit 事件，
 *    `updateComposingText` 在 `composing` 已被清空时用 `lastSelection.start` 当新 span 起点；
 * 3. 一旦这个缓存落后（典型是 0），宿主侧真实的 span 仍在 `[1, 5)`，适配层却以为 `[0, 4)`，
 *    第二次提交用 `start = 0` 去替换，把已上屏的「陈」连同 `lon` 一起吞掉，只剩「隆」。
 *
 * 因此这里优先使用**上一次自己刚落座的 remainder 区间**：如果当前提交的 composition 正好等于
 * 那个 remainder，说明 span 就是自己写的，起点以它为准。没有这种自证信息时退回原来的规则，
 * 并检查缓存光标是否落在区间内——落在外面就判定区间过期、按光标插入，宁可少删也不误删。
 */
object PartialCommitRange {

    data class Decision(
        val start: Int,
        /** 走了「宿主/composing 区间不可信，按光标插入」的兜底 */
        val stale: Boolean,
        /** 使用了上一次剩余拼音落座区间（自证信息） */
        val tracked: Boolean
    )

    fun resolve(
        composingStart: Int,
        composingLength: Int,
        hasComposition: Boolean,
        selectionLatestStart: Int,
        trackedRemainderStart: Int = -1,
        trackedRemainder: String = "",
        committedComposition: String = ""
    ): Decision {
        val trackedValid = trackedRemainderStart >= 0 &&
            trackedRemainder.isNotEmpty() &&
            trackedRemainder == committedComposition
        if (trackedValid) return Decision(trackedRemainderStart, stale = false, tracked = true)
        if (!hasComposition) return Decision(selectionLatestStart, stale = false, tracked = false)
        val end = composingStart + composingLength
        val cursorInside = selectionLatestStart >= composingStart && selectionLatestStart <= end
        return if (cursorInside) {
            Decision(composingStart, stale = false, tracked = false)
        } else {
            Decision(selectionLatestStart, stale = true, tracked = false)
        }
    }
}
