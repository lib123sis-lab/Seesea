/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * v0.5.8: `@` 上屏后的邮箱后缀候选不是引擎候选，没有分页事件；候选条只能靠自身按可见容量
 * 切片。以前直接把 8 个后缀整份塞给 RecyclerView，Flexbox 行只会画出前两个（其余在屏幕外，
 * 且行不可滚动），展开窗也拿不到完整列表。这个对象负责「按页切片」的纯逻辑，方便单测。
 */
internal object EmailChipPaging {

    /** 一页能放 [pageSize] 个时，[total] 个后缀共几页；非法输入返回 0。 */
    fun pageCount(total: Int, pageSize: Int): Int {
        if (total <= 0 || pageSize <= 0) return 0
        return (total + pageSize - 1) / pageSize
    }

    /** 把页码夹到 `[0, pageCount - 1]`，没有页时返回 0。 */
    fun clampPage(page: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        return page.coerceIn(0, pageCount - 1)
    }

    /** 取第 [page] 页的后缀切片；越界页码先夹紧，最后不足一页时返回剩下的全部。 */
    fun slice(chips: List<String>, pageSize: Int, page: Int): List<String> {
        if (chips.isEmpty() || pageSize <= 0) return emptyList()
        val pages = pageCount(chips.size, pageSize)
        val start = clampPage(page, pages) * pageSize
        if (start >= chips.size) return emptyList()
        return chips.subList(start, minOf(start + pageSize, chips.size)).toList()
    }
}
