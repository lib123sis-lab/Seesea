// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Test

class InkSessionChoicesTest {
    @Test fun twoExplicitCorrectionsOnlyChangeExistingAlternativesInThisSession() {
        val state = InkSessionChoices()
        val items = listOf("由", "甲", "田")
        fun order() = state.order(1L, true, items) { it }
        state.selected(1, 2, true, "由", "田")
        assertEquals(listOf("由", "田", "甲"), order())
        state.selected(1, 3, true, "由", "田")
        assertEquals(listOf("田", "由", "甲"), order())
        assertEquals("田", state.context(1, 3, true))
        assertEquals("", state.context(1, 4, true))
        assertEquals(items, state.order(1, false, items) { it })
        assertEquals(items, order())
        assertEquals("", state.context(2, 3, true))
    }

    @Test fun supplementaryCharactersAreOneChoice() {
        val state = InkSessionChoices()
        val items = listOf("吉", "士", "𠮷")
        repeat(2) { state.selected(1, 1, true, "吉", "𠮷") }
        assertEquals("𠮷", state.context(1, 1, true))
        assertEquals("𠮷", state.order(1, true, items) { it }.first())
        assertEquals(items, state.order(2, true, items) { it })
    }

    @Test fun contextOnlyBreaksTies() {
        fun item(s: String, score: Double) = HandwritingOverlayAssembly.Item(s, score)
        val groups = listOf(listOf(item("泥", .9), item("你", .8)), listOf(item("好", .6)))
        assertEquals("泥好", HandwritingOverlayAssembly.assemble(groups).first().text)
        val context = { a: String, b: String -> if (a+b == "你好") 1.0 else 0.0 }
        assertEquals("你好", HandwritingOverlayAssembly.assemble(groups, pairSupport = context).first().text)
        val clear = listOf(groups.first(), listOf(item("好", .95)))
        assertEquals("泥好", HandwritingOverlayAssembly.assemble(clear, pairSupport = context).first().text)
    }

    @Test fun internalDotDoesNotSplitEnclosureEvenOnScaledDisplays() {
        for (scale in listOf(1f, 3f, 6f)) {
            fun line(x: Int, y: Int, a: Int, b: Int, start: Long) = OverlaySegmentation.Stroke(
                listOf(floatArrayOf(scale*x, scale*y), floatArrayOf(scale*a, scale*b)), start, start+40)
            val box = listOf(line(0, 0, 100, 100, 0), line(100, 0, 100, 100, 50))
            val dot = line(10, 10, 15, 15, 120)
            assertEquals(1, OverlaySegmentation.segment(box + dot, 40f*scale).size)
            assertEquals(2, OverlaySegmentation.segment(box + line(160, 10, 180, 90, 120), 40f*scale).size)
            assertEquals(2, OverlaySegmentation.segment(box + line(10, 10, 15, 15, 900), 40f*scale).size)
        }
    }
}
