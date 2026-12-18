/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeighborKeyVariantsTest {

    @Test
    fun lastCharacterIsReplacedByItsNeighbors() {
        // 'w' 的邻键顺序：左 q、右 e，再下一行 a/s/d；最多 3 个。
        // 第一个 "qq" 是把 w 换成同排左侧的 q（前缀恰好也是 q），引擎查不到会自然丢弃。
        assertEquals(listOf("qq", "qe", "qa"), NeighborKeyVariants.variants("qw"))
    }

    @Test
    fun onlyTheLastCharacterChanges() {
        val preedit = "nihao"
        val variants = NeighborKeyVariants.variants(preedit)
        assertEquals(NeighborKeyVariants.MAX_VARIANTS, variants.size)
        assertTrue(variants.all { it.startsWith("niha") && it.length == preedit.length })
        assertFalse(variants.contains(preedit))
        assertTrue(variants.toSet().size == variants.size)
    }

    @Test
    fun maxIsRespected() {
        assertEquals(2, NeighborKeyVariants.variants("qw", 2).size)
        assertEquals(1, NeighborKeyVariants.variants("qw", 1).size)
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants("qw", 0))
        assertEquals(NeighborKeyVariants.MAX_VARIANTS, NeighborKeyVariants.variants("qw").size)
    }

    @Test
    fun tooShortInputProducesNothing() {
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants(""))
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants("q"))
    }

    @Test
    fun nonAsciiInputProducesNothing() {
        // 中文、数字、大写、混合串都不在邻键表里覆盖范围内。
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants("你好"))
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants("q你"))
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants("qw1"))
        assertEquals(emptyList<String>(), NeighborKeyVariants.variants("QW"))
    }
}
