/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The expanded candidate window renders [NineKeyLocalCandidates.expandedTexts], which may contain
 * deeper prefix suggestions that are not on the strip page. Taps must still route back to the
 * keyboard's commit path instead of being rejected because the word is not in [texts].
 */
class NineKeyLocalCandidatesTest {

    @After
    fun tearDown() {
        NineKeyLocalCandidates.clear()
    }

    @Test fun shortcutOwnershipEndsWhenPredictionsReplaceTheRun() {
        val rows = listOf(org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase("nh", 1, "你好"))
        NineKeyLocalCandidates.update(listOf("你好"), rows) {}
        assertEquals(rows, NineKeyLocalCandidates.shortcuts)
        NineKeyLocalCandidates.updateWithPrediction(listOf("世界")) {}
        assertTrue(NineKeyLocalCandidates.shortcuts.isEmpty())
    }

    @Test
    fun commitAcceptsExpandedExtraWords() {
        var committed: String? = null
        NineKeyLocalCandidates.update(listOf("撤销", "不知道")) { committed = it }
        NineKeyLocalCandidates.setExpandedExtra(listOf("深度候选"))

        assertTrue(NineKeyLocalCandidates.commit("深度候选"))
        assertEquals("深度候选", committed)
    }

    @Test
    fun commitAtUsesTheExpandedListOrder() {
        var committed: String? = null
        NineKeyLocalCandidates.update(listOf("撤销", "不知道")) { committed = it }
        NineKeyLocalCandidates.setExpandedExtra(listOf("深度候选"))

        assertTrue(NineKeyLocalCandidates.commitAt(1))
        assertEquals("不知道", committed)
        assertTrue(NineKeyLocalCandidates.commitAt(2))
        assertEquals("深度候选", committed)
        assertFalse(NineKeyLocalCandidates.commitAt(3))
    }

    @Test
    fun commitPassesUnknownLabelToKeyboardAndRequiresHandler() {
        var committed: String? = null
        NineKeyLocalCandidates.update(listOf("撤销")) { committed = it }
        // A chip label may be stale after pinning/reorder; it still reaches the keyboard,
        // which decides whether to commit it literally.
        assertTrue(NineKeyLocalCandidates.commit("不存在"))
        assertEquals("不存在", committed)
        NineKeyLocalCandidates.clear()
        committed = null
        assertFalse(NineKeyLocalCandidates.commit("撤销"))
        assertNull(committed)
        assertFalse(NineKeyLocalCandidates.commitAt(0))
    }

    @Test
    fun unrecognizedInputOffersLiteralCandidate() {
        var committed: String? = null
        NineKeyLocalCandidates.update(emptyList()) { committed = it }
        NineKeyLocalCandidates.setLiteralFallback("qzx", "原样上屏：qzx")

        assertEquals("qzx", NineKeyLocalCandidates.literalFallbackText())
        assertEquals("原样上屏：qzx", NineKeyLocalCandidates.literalFallbackLabel())
        assertTrue(NineKeyLocalCandidates.commit("原样上屏：qzx"))
        assertEquals("原样上屏：qzx", committed)

        NineKeyLocalCandidates.clear()
        assertEquals(null, NineKeyLocalCandidates.literalFallbackText())
        assertEquals(null, NineKeyLocalCandidates.literalFallbackLabel())
    }

    @Test
    fun placeholderIsCommittable() {
        var committed: String? = null
        NineKeyLocalCandidates.update(emptyList()) { committed = it }
        NineKeyLocalCandidates.setPlaceholder("2894")

        assertTrue(NineKeyLocalCandidates.commit("2894"))
        assertEquals("2894", committed)
    }
}
