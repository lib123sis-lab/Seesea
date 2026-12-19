// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import org.junit.Assert.*
import org.junit.Test

class HyHistoryTest {
    @Test fun editorOrderAlwaysIncludesEveryLanguage() {
        val reordered = HyPrompt.editorOrder("ja,xx,ja,zh")
        assertEquals(listOf(2, 0, 1), reordered.take(3))
        assertEquals(HyPrompt.languages.indices.toList(), reordered.sorted())
        assertEquals(HyPrompt.languages.indices.toList(), HyPrompt.editorOrder(null))
        assertEquals(0 to 1, HyPrompt.direction(reordered, 0, 1))
    }

    @Test fun oneDraftKeepsPinnedVersionsAndLeavesOtherSessionsAlone() {
        val partial = HyRecord("你好", "Hello")
        val pinned = partial.copy(pinned = true)
        val final = HyRecord("你好世界", "Hello world")
        assertEquals(listOf(final), HyHistory.merge(listOf(partial), final, partial))
        assertEquals(listOf(final, pinned), HyHistory.merge(listOf(pinned), final, partial))
        assertEquals(listOf(final, partial), HyHistory.merge(listOf(partial), final, null))
        assertEquals(listOf(pinned), HyHistory.merge(listOf(partial, pinned), partial, null))
    }

    @Test fun capIncludesPins() {
        val rows = (24 downTo 1).map { HyRecord("source$it","result$it",it == 1) }
        val trimmed = HyHistory.ordered(HyHistory.retained(rows))
        assertEquals(20,trimmed.size)
        assertEquals(rows.last(),trimmed.first())
        assertEquals(rows.take(19),trimmed.drop(1))
        val chronological = HyHistory.retained(rows)
        assertEquals(rows.last(), chronological.last())
        val unpinned = chronological.map { it.copy(pinned = false) }
        assertEquals(rows.take(19), HyHistory.retained(listOf(HyRecord("new","new")) + unpinned).drop(1))
        val fixed = rows.take(20).map { it.copy(pinned = true) }
        assertEquals(fixed,HyHistory.retained(listOf(rows[20])+fixed))
    }

    @Test fun languageOrderSurvivesMissingUnknownAndDuplicateTags() {
        assertEquals(listOf(2,0,1), HyPrompt.ordered(setOf("en","ja","zh"),"ja,xx,ja,zh"))
        assertEquals((0..6).toList(),HyPrompt.ordered(null,null))
    }
}
