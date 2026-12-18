package org.fcitx.fcitx5.android.input.inline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineRenderGenerationTest {
    @Test fun delayedInflationCannotReplaceNewerResponseOrClear() {
        val generation = InlineRenderGeneration()
        val editor = Any()
        val old = generation.begin(12, editor)
        var visible = ""
        val completeOld = { if (generation.accepts(old, 12, editor)) visible = "old" }
        val newer = generation.begin(12, editor)
        if (generation.accepts(newer, 12, editor)) visible = "new"
        completeOld()
        assertEquals("new", visible)
        generation.invalidate()
        visible = ""
        completeOld()
        assertEquals("", visible)
        assertFalse(generation.accepts(newer, 12, editor))
    }
    @Test fun editorAndConnectionIdentityAreRequired() {
        val generation = InlineRenderGeneration()
        val connection = Any()
        val ticket = generation.begin(5, connection)
        assertTrue(generation.accepts(ticket, 5, connection))
        assertFalse(generation.accepts(ticket, 6, connection))
        assertFalse(generation.accepts(ticket, 5, Any()))
        assertFalse(generation.accepts(ticket, 5, null))
    }
    @Test fun lateSurfaceCallbackAfterClearCannotReparent() {
        val generation = InlineRenderGeneration()
        val connection = Any()
        val surface = generation.begin(0, connection)
        var reparentCount = 0
        val onCreated = { if (generation.accepts(surface, 0, connection)) reparentCount++ }
        onCreated()
        generation.invalidate()
        onCreated()
        assertEquals(1, reparentCount)
    }
}
