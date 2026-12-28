// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.CommonReadings.Matches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NineKeySpellingMergeTest {
    @Test fun completionsPrecedeCorrectionsWithoutChangingTheOriginalExactList() {
        val matches = Matches(listOf("上海"), emptyList(), listOf("伤害"))
        val words = listOf("一二三四五", "上海虹桥", "上海市", "原样", "英文abc")
        val result = NineKeySpellingMerge.merge("74264", words, matches, null, null) { null }
        // The shared merge protects an existing leader when it is a verified completion.
        assertEquals(listOf("上海虹桥", "上海", "上海市", "原样", "英文abc", "伤害"), result)
        assertEquals(listOf("上海"), matches.exact)
    }

    @Test fun learnedWinnerAndVerifiedLongSpellingSurviveTheFilter() {
        val words = listOf("这是学过的", "上海虹桥站", "一二三四五")
        val matches = Matches(listOf("上海"), emptyList(), emptyList())
        val result = NineKeySpellingMerge.merge("74264", words, matches, words.first(), words.first()) {
            if (it == "上海虹桥站") "shang hai hong qiao zhan" else null
        }
        assertEquals(listOf(words.first(), "上海", "上海虹桥站"), result)
    }

    @Test fun anUnambiguousMixedReadingOnlyBeatsLongGuessesWithoutAWholeLeader() {
        val matches = Matches(emptyList(), listOf("上海虹桥"), emptyList())
        val words = listOf("一二三四五")
        fun head(code: String, whole: String?) = NineKeySpellingMerge.merge(code, words, matches, null, whole) {
            error("no spelling checks without exact matches")
        }.first()
        assertEquals("上海虹桥", head("74264", null))
        assertEquals(words.first(), head("74264", words.first()))
        assertEquals(words.first(), head("7426", null))
    }

    @Test fun familiarInitialsAreStableAndNeverDuplicated() {
        val matches = Matches(emptyList(), listOf("上海", "生活"), emptyList(), listOf("上海"))
        assertSame(matches, NineKeySpellingMerge.withFamiliarInitials(matches, emptyList()))
        val updated = NineKeySpellingMerge.withFamiliarInitials(matches, listOf("生活", "社会"))
        assertEquals(listOf("生活", "社会", "上海"), updated.abbreviated)
        assertEquals(updated.abbreviated, updated.priorityInitials)
    }
}
