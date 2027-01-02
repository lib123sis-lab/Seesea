// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keyboard

import org.junit.Assert.*
import org.junit.Test

class KeyboardModeVisibilityTest {
    @Test fun staleEnglishSelectionNeverOverridesTheEnabledOrder() {
        val ids = KeyboardMode.entries.map { it.id }
        for (mode in KeyboardMode.entries - KeyboardMode.English) {
            val state = KeyboardModeSnapshot(ids, listOf(mode.id), ids, "english", emptyMap())
            assertEquals(mode, state.selected)
            assertEquals(KeyboardMode.English, state.copy(enabledIds = state.enabledIds + "english").selected)
        }
    }

    @Test fun inkVisibilityFollowsMembershipNotSelectionOrOrder() {
        val all = KeyboardMode.compatible.map { it.id }
        val typing = KeyboardMode.Pinyin26.id
        val ink = KeyboardMode.Handwriting.id
        val snapshot = KeyboardModeSnapshot(all, listOf(typing), all, typing, emptyMap())
        assertFalse(snapshot.handwritingAdded)
        assertTrue(KeyboardMode.Handwriting in snapshot.missing)
        val added = snapshot.copy(enabledIds = listOf(ink, typing))
        assertTrue(added.handwritingAdded)
        assertTrue(added.copy(selectedId = ink).handwritingAdded)
        assertFalse(added.copy(enabledIds = listOf(typing)).handwritingAdded)
    }

    @Test fun writingAndForeignKeyboardsStayAdjacentWithoutOverwritingDraggedRows() {
        val all = KeyboardMode.compatible.map { it.id }
        val expected = listOf("wubi", "stroke", "handwriting", "english", "ja")
        assertEquals(expected, all.drop(5).take(5))
        assertEquals(KeyboardMode.entries.size, all.distinct().size)
        assertEquals(all, KeyboardModeStore.normalizeOrder(KeyboardMode.previousOrder))
        val manual = all.reversed()
        assertEquals(manual, KeyboardModeStore.normalizeOrder(manual))
        val base = KeyboardModeSnapshot(all, listOf("handwriting", "english"), all, "english", emptyMap())
        val added = listOf(KeyboardMode.Japanese, KeyboardMode.Stroke, KeyboardMode.Wubi).fold(base) { current, mode ->
            current.copy(enabledIds = current.including(mode))
        }
        assertEquals(expected, added.enabledIds)
    }

    @Test fun threeProfilesFollowNineKeyAndRespectManualOrder() {
        val all = KeyboardMode.compatible.map { it.id }
        val block = listOf("pinyin_26", "pinyin_9", "sp_xiaohe", "sp_ziranma", "sp_ms")
        assertEquals(block, all.take(block.size))
        assertEquals(all, KeyboardModeStore.normalizeOrder(KeyboardMode.entries.map { it.id }))
        val custom = listOf("english", "pinyin_9", "handwriting", "pinyin_26", "sp_ms")
        assertEquals(custom, KeyboardModeStore.normalizeOrder(custom).take(custom.size))
        val base = KeyboardModeSnapshot(all, listOf("pinyin_26", "pinyin_9", "handwriting", "english"),
            all, "english", emptyMap())
        val next = KeyboardMode.doublePinyin.reversed().fold(base) { state, mode ->
            state.copy(enabledIds = state.including(mode))
        }
        assertEquals(block + listOf("handwriting", "english"), next.enabledIds)
        assertEquals(KeyboardMode.English, next.selected)
        assertEquals(next.enabledIds, next.including(KeyboardMode.Microsoft))
        assertEquals(KeyboardMode.doublePinyin, base.missing.take(3))
    }
}
