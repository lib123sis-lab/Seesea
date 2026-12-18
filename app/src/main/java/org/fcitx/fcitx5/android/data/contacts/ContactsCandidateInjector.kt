// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.contacts

import android.content.Context
import org.fcitx.fcitx5.android.data.contacts.ContactCandidateIndex

/**
 * 17.4 接线层：把 [ContactsSuggestion] 的本地匹配结果交给候选条，供
 * [ContactCandidateIndex] 把命中项标成 👤 联系人 chip。
 *
 * 触点约定：
 * - 每次产生联系人候选时调用 [suggest]（候选条按 preedit 取前 [DEFAULT_LIMIT] 条）；
 * - 每次调用都会**整体重装**索引：命中时装入这次上屏的文本（姓名/号码/邮箱），
 *   未命中、开关关闭、权限被拒绝时装入空表，所以旧名字不会被误标成联系人；
 * - 关开关 / 拒绝权限 / 撤回权限时调用 [clear]，同时清掉联系人内存缓存；
 * - 索引里只有本次可见候选的文本，最多 [MAX_INDEXED] 条，全部在内存里，不写盘、不上传。
 */
internal class ContactsCandidateInjector(
    private val suggestion: ContactsSuggestion,
    private val install: (Iterable<String>) -> Unit,
) {

    /**
     * 取联系人候选并同步刷新 chip 索引，返回可直接上屏的文本列表。
     * 权限不足或开关关闭时返回空列表并清空索引（回退成普通候选，不影响其它来源）。
     */
    fun suggest(text: String, limit: Int = DEFAULT_LIMIT): List<String> {
        val matches = suggestion.suggest(text, limit)
        install(matches.take(MAX_INDEXED).map { it.text })
        return matches.map { it.text }
    }

    companion object {
        /** 每次按键最多给多少条联系人候选；候选条窗口本身还有限长。 */
        const val DEFAULT_LIMIT = 8

        /** chip 索引最多保留多少条文本，防止联系人特别多时无限增长。 */
        const val MAX_INDEXED = 64

        fun forContext(context: Context): ContactsCandidateInjector =
            ContactsCandidateInjector(
                ContactsSuggestion.getInstance(context),
                { names ->
                    // 三.3A：chip 索引与统一候选入口的快照必须同步重装，否则两处会看到不同的联系人。
                    ContactCandidateIndex.install(names)
                    ContactsCandidateIndexSnapshot.install(names)
                },
            )

        /** 关开关、拒绝/撤回权限时调用：联系人缓存、chip 索引与统一入口快照一起清空。 */
        fun clear(context: Context) {
            ContactsSuggestion.clearCache(context)
            ContactCandidateIndex.clear()
            ContactsCandidateIndexSnapshot.clear()
        }
    }
}
