/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Round-trip of the G26 drag multiplier through [KeyboardHeightDragPreferences].
 *
 * The Android adapter is a two-line wrapper around [KeyboardHeightDragStore], so the in-memory
 * store below is the whole persistence logic under test; the module has no Robolectric.
 */
class KeyboardHeightDragPersistenceTest {

    private class MemoryStore(private var value: Float? = null) : KeyboardHeightDragStore {
        var writes = 0
            private set

        override fun read(): Float? = value

        override fun write(ratio: Float) {
            writes++
            value = ratio
        }
    }

    @Test
    fun neverDraggedReadsTheDefaultWithoutWriting() {
        val store = MemoryStore()
        assertEquals(
            KeyboardHeightDragPolicy.DEFAULT_RATIO,
            KeyboardHeightDragPreferences.load(store),
            0f
        )
        assertEquals("reading must not touch the prefs", 0, store.writes)
        assertNull(store.read())
    }

    @Test
    fun aSavedRatioIsReadBackUnchanged() {
        val store = MemoryStore()
        val written = KeyboardHeightDragPreferences.save(store, 1.2f)
        assertEquals(1.2f, written, 0f)
        assertEquals(1, store.writes)
        assertEquals(1.2f, store.read()!!, 0f)
        assertEquals(1.2f, KeyboardHeightDragPreferences.load(store), 0f)
    }

    @Test
    fun outOfRangeRatiosAreStoredClampedToTheBand() {
        val low = MemoryStore()
        assertEquals(KeyboardHeightDragPolicy.MIN_RATIO, KeyboardHeightDragPreferences.save(low, 0.1f), 0f)
        assertEquals(KeyboardHeightDragPolicy.MIN_RATIO, low.read()!!, 0f)

        val high = MemoryStore()
        assertEquals(KeyboardHeightDragPolicy.MAX_RATIO, KeyboardHeightDragPreferences.save(high, 9f), 0f)
        assertEquals(KeyboardHeightDragPolicy.MAX_RATIO, high.read()!!, 0f)
    }

    @Test
    fun corruptStoredValueFallsBackToTheDefault() {
        for (stored in floatArrayOf(Float.NaN, -1f, 0f)) {
            assertEquals(
                "$stored must not become a keyboard height",
                KeyboardHeightDragPolicy.DEFAULT_RATIO,
                KeyboardHeightDragPreferences.load(MemoryStore(stored)),
                0f
            )
        }
    }

    @Test
    fun aStoredValueInsideTheBandIsKept() {
        assertEquals(0.75f, KeyboardHeightDragPreferences.load(MemoryStore(0.75f)), 0f)
        assertEquals(1.3f, KeyboardHeightDragPreferences.load(MemoryStore(1.3f)), 0f)
    }

    @Test
    fun savingAndLoadingAgreeForEveryStepOfADrag() {
        // Same path the handle walks: a burst of live values, one write on release.
        val store = MemoryStore()
        for (ratio in floatArrayOf(1.0f, 0.95f, 0.9f, 0.85f, 0.8f, 0.75f)) {
            KeyboardHeightDragPreferences.save(store, ratio)
            assertEquals(ratio, KeyboardHeightDragPreferences.load(store), 0f)
        }
        assertEquals(6, store.writes)
    }
}
