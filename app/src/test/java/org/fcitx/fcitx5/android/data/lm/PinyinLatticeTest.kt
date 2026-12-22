/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.fcitx.fcitx5.android.input.candidates.sentence.PinyinLattice

import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinLatticeTest {
    @Test fun cutsApplyBeforeThePathLimit() {
        assertEquals(listOf(listOf("xi","an")), PinyinLattice.segmentations("xi'an", table()))
        val paths = PinyinLattice.segmentations("xi’anxianxianxian", table())
        assertEquals(PinyinLattice.MAX_PATHS, paths.size)
        assertTrue(paths.all { it.take(2) == listOf("xi", "an") })
        assertTrue(PinyinLattice.segmentations("xian".repeat(32) + "q", table()).isEmpty())
    }


    private fun table(): NineKeySyllables = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("ni", "64", 100),
            NineKeySyllables.Entry("hao", "426", 100),
            NineKeySyllables.Entry("xi", "94", 100),
            NineKeySyllables.Entry("an", "26", 100),
            NineKeySyllables.Entry("xian", "9426", 100),
            NineKeySyllables.Entry("wo", "96", 100),
            NineKeySyllables.Entry("xi", "94", 90),
        )
    )

    @Test
    fun segmentsACommonTwoSyllableRun() {
        val paths = PinyinLattice.segmentations("nihao", table())
        assertTrue(paths.isNotEmpty())
        assertEquals(listOf("ni", "hao"), paths.first())
    }

    @Test
    fun keepsAlternativeSplitsForTheSameRun() {
        val paths = PinyinLattice.segmentations("xian", table())
        assertTrue("expected at least two paths, got $paths", paths.size >= 2)
        assertTrue(paths.contains(listOf("xian")))
        assertTrue(paths.contains(listOf("xi", "an")))
    }

    @Test
    fun ambiguousRunsAreCapped() {
        val paths = PinyinLattice.segmentations("xian", table())
        assertTrue(paths.size <= PinyinLattice.MAX_PATHS)
    }

    @Test
    fun nonsenseRunYieldsNoPath() {
        assertEquals(emptyList<List<String>>(), PinyinLattice.segmentations("qqqq", table()))
    }

    @Test
    fun lettersAreNormalised() {
        val paths = PinyinLattice.segmentations("NI HAO", table())
        assertEquals(listOf("ni", "hao"), PinyinLattice.primary("NI HAO", table()))
        assertTrue(paths.isNotEmpty())
    }

    @Test
    fun missingTableYieldsNoPaths() {
        assertEquals(emptyList<List<String>>(), PinyinLattice.segmentations("nihao", null))
    }

    @Test
    fun primaryPrefersTheLongestSyllable() {
        assertEquals(listOf("xian"), PinyinLattice.primary("xian", table()))
    }
}
