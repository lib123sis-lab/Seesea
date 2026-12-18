/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CandidateMergeTest {

    private fun merge(
        local: List<String> = emptyList(),
        engine: List<String> = emptyList(),
        indices: IntArray = IntArray(engine.size) { it },
        total: Int = engine.size,
    ) = CandidateMerge.merge(local, engine.toTypedArray(), indices, total)

    @Test
    fun localCandidatesComeFirstWithNegativeIndices() {
        val merged = merge(local = listOf("可不可以", "凌晨旧戏"), engine = listOf("可惜"))
        assertArrayEquals(arrayOf("可不可以", "凌晨旧戏", "可惜"), merged.texts)
        assertArrayEquals(intArrayOf(-1, -2, 0), merged.nativeIndices)
        assertEquals(3, merged.total)
    }

    @Test
    fun engineDuplicateOfLocalChipIsDropped() {
        val merged = merge(
            local = listOf("可不可以"),
            engine = listOf("可不可以", "可以", "可是"),
            indices = intArrayOf(0, 1, 2),
            total = 3,
        )
        assertArrayEquals(arrayOf("可不可以", "可以", "可是"), merged.texts)
        // The surviving engine words keep their native indices, so clicking them still works.
        assertArrayEquals(intArrayOf(-1, 1, 2), merged.nativeIndices)
    }

    @Test
    fun totalAccountsForDroppedEngineWords() {
        val merged = merge(
            local = listOf("可不可以"),
            engine = listOf("可不可以", "可以"),
            indices = intArrayOf(0, 1),
            total = 40,
        )
        // 40 engine + 1 local - 1 duplicate. A naive total+local.size would claim 41.
        assertEquals(40, merged.total)
    }

    @Test
    fun totalNeverBelowRenderedCount() {
        val merged = merge(
            local = listOf("a", "b"),
            engine = listOf("a", "b"),
            indices = intArrayOf(0, 1),
            total = 0,
        )
        assertEquals(2, merged.total)
    }

    @Test
    fun emptyLocalKeepsEnginePageUntouched() {
        val merged = merge(engine = listOf("你好", "你"), total = 9)
        assertArrayEquals(arrayOf("你好", "你"), merged.texts)
        assertArrayEquals(intArrayOf(0, 1), merged.nativeIndices)
        assertEquals(9, merged.total)
    }

    @Test
    fun emptyEngineKeepsLocalChips() {
        val merged = merge(local = listOf("谢谢"), engine = emptyList(), total = 0)
        assertArrayEquals(arrayOf("谢谢"), merged.texts)
        assertArrayEquals(intArrayOf(-1), merged.nativeIndices)
        assertEquals(1, merged.total)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mismatchedEngineArraysAreRejected() {
        CandidateMerge.merge(listOf("x"), arrayOf("a", "b"), intArrayOf(0), 2)
    }
}
