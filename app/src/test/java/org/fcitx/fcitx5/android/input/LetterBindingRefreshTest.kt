// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LetterBindingRefreshTest {
    private val b = KeyRef("pinyin_26", "b")
    private val englishB = KeyRef("english", "b")
    private val tap = KeySlot(b, KeyGesture.TAP)
    private val hold = KeySlot(b, KeyGesture.HOLD)
    private val other = KeySlot(englishB, KeyGesture.UP)
    private val bar = KeySlot(KeyRef("bar", "liftL"), KeyGesture.TAP)

    @Test fun comparesBothDirectionsAndGroupsByPhysicalKeyAndLayout() {
        val original = mapOf(tap to KeyBinding.Text("old"), other to KeyBinding.Off, bar to KeyBinding.Tool("lift:voice"))
        val edited = original + (tap to KeyBinding.Text("new")) + (hold to KeyBinding.Symbols(listOf("!")))
        assertEquals(setOf(b), LetterBindingRefresh.changedKeys(original, edited))
        assertEquals(setOf(b), LetterBindingRefresh.changedKeys(edited, original))
        assertEquals(setOf(b, englishB), LetterBindingRefresh.changedKeys(edited, original - other))
        assertEquals(emptySet<KeyRef>(), LetterBindingRefresh.changedKeys(original, original.toList().reversed().toMap()))
    }

    @Test fun structuralAndNonLetterEditsFallBackEvenInAMixedBatch() {
        val letters = mapOf(tap to KeyBinding.Text("new"))
        for (key in listOf(bar.key, KeyRef("pinyin_26", "caps"), KeyRef("pinyin_26", "space"),
            KeyRef("pinyin_9", "n2"), KeyRef("symbols", "b"), KeyRef("stroke", "一"))) {
            val mixed = letters + (KeySlot(key, KeyGesture.HOLD) to KeyBinding.Off)
            assertNull(LetterBindingRefresh.changedKeys(emptyMap(), mixed))
            assertNull(LetterBindingRefresh.changedKeys(mixed, emptyMap()))
        }
    }
}
