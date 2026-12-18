/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

/**
 * 原生 commit 回调的单调计数：候选调度用它判断这次 select 是否真的把文本送进了宿主。
 * 由 [Fcitx.handleFcitxEvent] 在 Java 侧收到 commit 事件时自增（native 回调是同步的）。
 */
internal object NativeCommitSignal {
    @Volatile
    var seq: Long = 0L
}
