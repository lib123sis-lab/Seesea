/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.preedit

/**
 * 提交后引擎可能把上一轮的 preedit 再回显一次（26 键 `ni bu shi`、九键 `xuancheng` 都会出现）。
 *
 * [CommitPreeditGuard] 负责在服务层吞掉这类回显，但候选栏上的 preedit 条是独立渲染的：
 * 只要引擎事件晚到，条上就会重新出现已经提交掉的拼音。
 *
 * 这个门现在只是 [PreeditLifecycle] 的薄适配层：拼写归一化、回显窗口、以及“新的 preedit 立即
 * 放行并解除”的语义都由生命周期统一持有，避免服务层守卫、UI 门、可见性硬门三套期望值各算各的。
 */
internal object PreeditEchoGate {

    fun recordAll(texts: Collection<String?>) {
        PreeditLifecycle.armEcho(texts)
    }

    fun shouldDrop(preedit: String): Boolean = PreeditLifecycle.shouldDropEcho(preedit)

    fun clear() {
        PreeditLifecycle.clearEcho()
    }
}
