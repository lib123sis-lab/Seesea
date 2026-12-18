// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.contacts

/**
 * 三.3A：联系人候选的只读快照。
 *
 * [org.fcitx.fcitx5.android.data.contacts.ContactCandidateIndex] 只回答“这个文本是不是联系人”
 * （`contains` / `isEmpty`），没有可遍历的读取口，而统一候选入口需要按前缀自己过滤。
 * 这个对象与它同步保存一份列表：生产路径里 [ContactsCandidateInjector.forContext] 在每次
 * 联系人联想后同时写入两处，开关关闭 / 权限拒绝 / 撤回权限时一起清空。
 *
 * 纯内存、无 Android 依赖，因此 [org.fcitx.fcitx5.android.input.candidates.ContactsCandidateSource]
 * 可以在 JVM 单测里直接用。
 */
internal object ContactsCandidateIndexSnapshot {

    @Volatile
    private var installed: List<String> = emptyList()

    /** 整体重装，语义与 `ContactCandidateIndex.install` 一致：旧名字不会残留。 */
    fun install(values: Iterable<String>) {
        val next = ArrayList<String>()
        val seen = HashSet<String>()
        for (value in values) {
            if (value.isBlank()) continue
            if (!seen.add(value)) continue
            next += value
        }
        installed = next
    }

    /** 当前已安装的名字；未安装、开关关闭或权限被拒绝时为空表。 */
    fun names(): List<String> = installed

    fun clear() {
        installed = emptyList()
    }
}
