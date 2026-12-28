// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class InputSessionLifecycleTest {
    @Test fun hardwareEditorSurvivesHideAndReopeningInvalidatesPendingRelease() = runBlocking {
        var physical = true
        var clipboard = false
        var releases = 0
        var stillIdle: (() -> Boolean)? = null
        val session = InputSessionLifecycle(this, { physical }, { clipboard = it }, { 0L }) {
            stillIdle = it
            releases++
        }
        session.activate()
        session.hide()
        yield()
        assertTrue(clipboard)
        assertEquals(0, releases)
        physical = false
        session.reevaluate()
        session.hide()
        yield()
        assertEquals(1, releases)
        assertTrue(stillIdle!!())
        val before = session.epoch
        session.activate()
        assertFalse(stillIdle!!())
        assertFalse(session.canDeactivate(before))
        session.finish()
        assertFalse(clipboard)
        session.activate()
        yield()
        assertEquals(1, releases)
        session.destroy()
        session.hide()
        session.activate()
        assertFalse(clipboard)
        assertFalse(session.active)
        assertFalse(session.canRelease(session.epoch))
    }
}
