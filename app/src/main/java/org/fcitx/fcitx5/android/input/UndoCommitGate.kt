// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

/**
 * U5：长按退格「撤回上一次上字」的纯 JVM 判定，单独成文件以便单元测试。
 *
 * 判定放在 [UndoCommitGate] 里（单元测试直接引用；本模块的单元测试源集对顶层 internal 函数
 * 的解析不稳定，同包顶层函数只保留一个转调的别名给生产代码调用）。
 */

/** U5：长按退格只能撤回这个时间窗内的上一次上字。 */
internal const val UNDO_COMMIT_WINDOW_MS = 30_000L

internal object UndoCommitGate {

    /**
     * U5：长按退格撤回「上一次上字」的纯触发条件。
     *
     * - [preeditEmpty]：候选区还有未上字的内容时不撤，避免回退把 preedit 也吃掉。
     * - [committedLength] > 0：只有记住过提交长度（真的上过字）才可能撤。
     * - [lastCommitAtMs] > 0 且在 [UNDO_COMMIT_WINDOW_MS] 内：太久以前的上字不再视为「上一次」，
     *   否则用户会莫名其妙丢掉几十秒前才写下的字；时钟回拨（age < 0）也视为过期。
     */
    fun canUndoLastCommit(
        nowMs: Long,
        lastCommitAtMs: Long,
        preeditEmpty: Boolean,
        committedLength: Int
    ): Boolean {
        if (!preeditEmpty) return false
        if (committedLength <= 0) return false
        if (lastCommitAtMs <= 0L) return false
        val age = nowMs - lastCommitAtMs
        return age in 0..UNDO_COMMIT_WINDOW_MS
    }
}

/** 生产代码入口（见 [UndoCommitGate.canUndoLastCommit]）。 */
internal fun canUndoLastCommit(
    nowMs: Long,
    lastCommitAtMs: Long,
    preeditEmpty: Boolean,
    committedLength: Int
): Boolean = UndoCommitGate.canUndoLastCommit(nowMs, lastCommitAtMs, preeditEmpty, committedLength)
