// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

package org.fcitx.fcitx5.android.ui.main.settings.widgets

/**
 * M-13 / §07：进程内「一个键 → 一个 [SwitchWriteController]」的登记处。
 *
 * 同一个设置可能同时出现在多个入口（例如首页胶囊、主题与外观页、键盘内快捷设置）。
 * 只要它们用同一个 [key] 从这里取控制器，就共享同一条真值、同一把防重入门闩，
 * 成功时也会一起刷新，而不是各写各的。
 *
 * - [store] 只在第一次登记时使用；之后同一 [key] 复用已登记的控制器，避免两套
 *   状态机并存。store 实现必须是应用级、不持有 Activity/Fragment。
 * - [commitBeforeAction] 同理，只对首次登记生效。
 * - [refreshAll] 适合 `onResume` 时兜底：外部（系统设置、另一个页面、备份恢复）
 *   改过值后，把所有已登记入口拉回持久化真值。
 * - [clear] 仅用于测试/诊断，生产页面不要调用。
 */
object SwitchWriteHub {

    private val lock = Any()
    private val controllers = LinkedHashMap<String, SwitchWriteController>()

    fun controller(
        key: String,
        store: SwitchStore,
        commitBeforeAction: Boolean = false,
    ): SwitchWriteController = synchronized(lock) {
        controllers.getOrPut(key) {
            SwitchWriteController(key, store, commitBeforeAction)
        }
    }

    fun existing(key: String): SwitchWriteController? = synchronized(lock) {
        controllers[key]
    }

    /** 某个键被外部改过后，主动刷新它的全部入口。 */
    fun refresh(key: String) {
        existing(key)?.refresh()
    }

    /** 所有已登记开关回到持久化真值；不会触发写盘。 */
    fun refreshAll() {
        val snapshot = synchronized(lock) { controllers.values.toList() }
        snapshot.forEach { it.refresh() }
    }

    fun clear() = synchronized(lock) {
        controllers.clear()
    }
}
