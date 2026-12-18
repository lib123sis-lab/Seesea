/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S2 race matrix: one axis at a time flipped away from the happy path, then combined.
 *
 * The identity token stands in for the editor connection: nothing Android-specific is needed to
 * prove that a queued action only lands in the editor that queued it.
 */
class StaleEditGuardTest {

    private val connection = Any()
    private val otherConnection = Any()

    private fun allows(
        owner: Long = 7L,
        session: Long = 7L,
        captured: Any? = connection,
        current: Any? = connection,
        generation: Long = 3L,
        currentGeneration: Long = 3L,
        shown: Boolean = true
    ) = StaleEditGuard.allows(owner, session, captured, current, generation, currentGeneration, shown)

    @Test
    fun currentEditorAndSessionPass() {
        assertTrue(allows())
        assertFalse(
            StaleEditGuard.isStale(7L, 7L, connection, connection, 3L, 3L, true)
        )
    }

    @Test
    fun sessionSwitchDropsAction() {
        assertFalse(allows(session = 8L))
    }

    @Test
    fun recreatedConnectionDropsAction() {
        assertFalse(allows(current = otherConnection))
    }

    @Test
    fun missingCapturedConnectionDropsAction() {
        assertFalse(allows(captured = null))
    }

    @Test
    fun directEditGenerationBumpDropsAction() {
        assertFalse(allows(currentGeneration = 4L))
    }

    @Test
    fun hiddenInputViewDropsAction() {
        assertFalse(allows(shown = false))
    }

    @Test
    fun threeIndependentAxesCombine() {
        // 5 axes x 3 states (unchanged / changed / absent) is the full matrix contract; the
        // interesting combinations are the ones where two axes change at once.
        assertFalse(allows(session = 9L, current = otherConnection))
        assertFalse(allows(current = otherConnection, currentGeneration = 9L))
        assertFalse(allows(session = 9L, shown = false))
        assertTrue(allows(owner = 9L, session = 9L))
    }
}
