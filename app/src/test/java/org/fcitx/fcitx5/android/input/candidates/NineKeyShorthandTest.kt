/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyShorthandTest {

    private val syllables = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("wo", "96", 50),
            NineKeySyllables.Entry("shi", "744", 40),
            NineKeySyllables.Entry("za", "92", 10),
        )
    )

    @Test
    fun curatedRunKeepsReadableInitials() {
        assertEquals("zs", NineKeyShorthand.initials("97", syllables))
    }

    @Test
    fun otherRunsUseTheMostFrequentSyllableInitial() {
        // 9 -> wo (w), 7 -> shi (s), 9 -> wo (w)
        assertEquals("wsw", NineKeyShorthand.initials("979", syllables))
    }
}
