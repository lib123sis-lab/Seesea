/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class EmailChipPagingTest {

    private val eight = listOf(
        "qq.com", "gmail.com", "163.com", "outlook.com",
        "126.com", "hotmail.com", "icloud.com", "yahoo.com",
    )

    @Test
    fun capacityTwoSlicesEightChipsIntoFourPages() {
        // 真机 1080px 条只能放下 ~2 个后缀，8 个后缀必须分 4 页，而不是只显示前 2 个。
        assertEquals(4, EmailChipPaging.pageCount(8, 2))
        assertEquals(listOf("qq.com", "gmail.com"), EmailChipPaging.slice(eight, 2, 0))
        assertEquals(listOf("163.com", "outlook.com"), EmailChipPaging.slice(eight, 2, 1))
        assertEquals(listOf("icloud.com", "yahoo.com"), EmailChipPaging.slice(eight, 2, 3))
    }

    @Test
    fun lastPageMayBeShort() {
        // 8 个 / 每页 3 个 = 3 页，最后一页只剩 2 个。
        assertEquals(listOf("icloud.com", "yahoo.com"), EmailChipPaging.slice(eight, 3, 2))
    }

    @Test
    fun outOfRangePageIsClamped() {
        assertEquals(listOf("qq.com", "gmail.com"), EmailChipPaging.slice(eight, 2, -5))
        assertEquals(listOf("icloud.com", "yahoo.com"), EmailChipPaging.slice(eight, 2, 99))
    }

    @Test
    fun pageCountHandlesDegenerateInput() {
        assertEquals(0, EmailChipPaging.pageCount(0, 2))
        assertEquals(0, EmailChipPaging.pageCount(8, 0))
        assertEquals(emptyList<String>(), EmailChipPaging.slice(emptyList(), 2, 0))
        assertEquals(emptyList<String>(), EmailChipPaging.slice(eight, 0, 0))
    }

    @Test
    fun fullSliceKeepsAllChipsOnOnePage() {
        assertEquals(1, EmailChipPaging.pageCount(8, 8))
        assertEquals(eight, EmailChipPaging.slice(eight, 8, 0))
    }
}
