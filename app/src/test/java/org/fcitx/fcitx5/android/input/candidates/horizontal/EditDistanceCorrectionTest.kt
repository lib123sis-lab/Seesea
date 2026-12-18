/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditDistanceCorrectionTest {

    @Test
    fun onlyLongAsciiPreeditsAreEligible() {
        assertFalse(EditDistanceCorrection.isEligible("ab"))
        assertFalse(EditDistanceCorrection.isEligible("中文ab"))
        assertTrue(EditDistanceCorrection.isEligible("xyz"))
    }

    @Test
    fun missingCharacterVariantFindsZhongguo() {
        assertTrue("zhongguo" in EditDistanceCorrection.variants("zongguo"))
    }

    @Test
    fun extraCharacterVariantFindsZhongguo() {
        assertTrue("zhongguo" in EditDistanceCorrection.variants("zhongguoo"))
    }

    @Test
    fun transpositionVariantFindsZhongguo() {
        assertTrue("zhongguo" in EditDistanceCorrection.variants("zhoongguo"))
    }

    @Test
    fun variantsAreUniqueAndCapped() {
        val variants = EditDistanceCorrection.variants("zongguo", 128)
        assertTrue(variants.size <= 128)
        assertTrue(variants.size == variants.distinct().size)
        assertFalse("zongguo" in variants)
    }
}
