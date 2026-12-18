/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 「刚刚上屏的文本以 `@` 结尾」这个状态机，抽成纯 Kotlin，方便单测（Android 的
 * [android.util.Log] 在 JVM 单测里不可用，所以状态与日志分开）。
 *
 * 26 键的 `@` 是立即上屏的符号：上屏后编辑器里已经有 `@`、preedit 为空。候选条只能在
 * 「上屏出口」记账，而出口是唯一的 [org.fcitx.fcitx5.android.input.FcitxInputMethodService.commitText]，
 * 所以这里不做任何输入法内部判断，只回答「上一次落屏的最后一个字符是不是 @」。
 */
internal class EmailChipState {

    var armed: Boolean = false
        private set

    /**
     * G85：`@` 前那一段小写字母本地部分（`zhang`）。`@` 之后只要落了任何字符就清空，
     * 因为那时候选条已经回到「补后缀」的语义，本地部分补全不再成立。
     */
    var localPart: String = ""
        private set

    /**
     * 记一次落屏。
     *
     * @param beforeAt 落屏**之前**光标前的文本（可截断）。26 键的 `@` 是立即上屏的，
     *   本地部分的字母是逐字上屏的、不在这次 payload 里，所以需要靠它把
     *   「`zhang` 已上屏、这次只落了 `@`」补回来。
     * @return 状态是否发生变化（调用方据此决定要不要重画候选条）
     */
    fun noteCommitted(text: String, beforeAt: String? = null): Boolean {
        if (text.isEmpty()) return false
        if (text.endsWith("@")) {
            // 一次落屏就带本地部分（粘贴 `zhangwei@`）时用 payload，否则回退到光标前文本。
            val typed = text.dropLast(1).takeLastWhile { it in 'a'..'z' }
            val next = typed.ifEmpty { beforeAt.orEmpty().takeLastWhile { it in 'a'..'z' } }
            val changed = !armed || localPart != next
            armed = true
            localPart = next
            return changed
        }
        // 非 @ 落屏：`@` 后的第一个字符就离开这个状态。
        if (!armed) return false
        armed = false
        localPart = ""
        return true
    }

    /** @return 状态是否发生变化 */
    fun clear(): Boolean {
        if (!armed && localPart.isEmpty()) return false
        armed = false
        localPart = ""
        return true
    }
}
