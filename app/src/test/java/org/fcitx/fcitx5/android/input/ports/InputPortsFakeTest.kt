// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.ports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputPortsFakeTest {

    @Test
    fun portsCanBeFakedWithoutAndroidViews() {
        val selected = mutableListOf<Pair<Int, String>>()
        val candidate = CandidatePort { index, text ->
            { selected += index to text }
        }
        var visible = false
        val toolbar = ToolbarPort { visible = it }
        val attached = mutableListOf<String>()
        val window = object : WindowPort<String> {
            override fun onWindowAttached(window: String) {
                attached += window
            }

            override fun onWindowDetached(window: String) {
                attached.remove(window)
            }
        }

        val action = candidate.selectionAction(0, "可不可以")
        assertTrue(selected.isEmpty())
        action()
        toolbar.setVisible(true)
        window.onWindowAttached("keyboard")
        window.onWindowDetached("keyboard")

        assertEquals(listOf(0 to "可不可以"), selected)
        assertTrue(visible)
        assertEquals(emptyList<String>(), attached)
    }
}