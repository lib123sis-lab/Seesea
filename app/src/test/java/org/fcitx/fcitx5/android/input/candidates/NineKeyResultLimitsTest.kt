/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyResultLimitsTest {

    @Test
    fun singleSyllablePutsSinglesFirst() {
        val result = NineKeyResultLimits.compose(
            ordered = listOf("我和", "我", "窝", "握"),
            singles = listOf("我", "窝", "握"),
            doubles = listOf("我和"),
            shorthand = emptyList(),
            singleSyllable = true,
        )
        assertEquals(listOf("我", "窝", "握", "我和"), result)
    }

    @Test
    fun stripNeverExceedsLimit() {
        val ordered = (1..40).map { "w$it" }
        val result = NineKeyResultLimits.compose(ordered, emptyList(), emptyList(), emptyList(), false)
        assertEquals(30, result.size)
        assertTrue(result.containsAll(ordered.take(30)))
    }

    @Test
    fun shorthandIsKeptEvenBelowTheTopWords() {
        val result = NineKeyResultLimits.compose(
            ordered = listOf("一起", "责任", "一生"),
            singles = emptyList(),
            doubles = listOf("一起", "责任"),
            shorthand = listOf("战双"),
            singleSyllable = false,
        )
        assertTrue(result.contains("战双"))
        assertTrue(result.indexOf("战双") < result.size)
    }
}
