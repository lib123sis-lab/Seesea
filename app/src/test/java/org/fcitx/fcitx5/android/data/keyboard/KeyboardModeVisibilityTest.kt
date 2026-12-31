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
}
