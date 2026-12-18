// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.junit.Assert.*
import org.junit.Test

class NineKeyPublicationTest {
    @Test fun onlySegmentContinuationNarrowsDigitCollisions() {
        val index = CommonReadings.build(sequenceOf("吃什么	chi shen me", "爱上你	ai shang ni", "传送门\tchuan song men"))
        fun publish(carried: String?) = NineKeyPublication.assemble(
            "276", listOf("吃什么", "阿婆", "爱上你", "传送门", "个人词"), null, null, index, true,
            setOf("池"), setOf("个人词"), carried,
            NineKeyPublication.Sources(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), setOf("个人词"))
        ) { listOf("吃", "持", "池", "尺") }
        val tail = publish("吃什么")
        assertTrue(tail.focusedTail)
        assertEquals(listOf("吃什么", "吃", "持", "尺", "个人词"), tail.words)
        assertTrue(tail.chips.all { it.remainingDigits == "76" })
        assertTrue("阿婆" in publish(null).words)
    }

    @Test fun chosenReadingWinsOverStaleSegmentation() {
        assertEquals(2, NineKeyCommitSpan.fallback("64426", "64", "64426"))
        assertEquals(3, NineKeyCommitSpan.fallback("64426", "22", "644"))
        assertEquals(5, NineKeyCommitSpan.fallback("64426", "", null))
    }
}
