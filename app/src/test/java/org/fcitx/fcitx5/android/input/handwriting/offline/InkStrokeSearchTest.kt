// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import java.io.File
import org.fcitx.fcitx5.android.input.keyboard.CodeTable
import org.junit.Assert.*
import org.junit.Test

class InkStrokeSearchTest {
    @Test fun exactAndOneEdit() {
        val table = CodeTable(File("src/main/assets/keyboards/stroke.bin").inputStream())
        val search = InkStrokeSearch(table::exactStroke, null)
        assertEquals("国", table.exactStroke("szhhshnh").first())
        for (code in listOf("szhhshnh", "szhhshn", "sszhhshnh", "zshhshnh", "szhhshph", "szhzhnh")) {
            assertTrue(code, "国" in search.variants(code) {})
        }
        assertTrue(table.exactStroke("zzzzzzzzzzzzzzzzzzz").isEmpty())
        assertEquals(listOf("𠮷"), HandwritingFusion.supplement(emptyList(), listOf("𠮷", "𠮷")) { it })
    }

    @Test fun relativeSpansBreakIdenticalCodes() {
        fun bar(y: Float, width: Float) = arrayOf(floatArrayOf(0f, y), floatArrayOf(width, y))
        val glyph = listOf(bar(0f, 90f), bar(1f, 1f), bar(30f, 50f))
        assertTrue(InkStrokeSearch.barEvidence("hsh", "士", glyph) > 0f)
        assertTrue(InkStrokeSearch.barEvidence("hsh", "土", glyph) < 0f)
        assertEquals(0f, InkStrokeSearch.barEvidence("hsh", "土", glyph.reversed()), 0f)
    }

    @Test fun classifyMotion() {
        fun stroke(x: Int, y: Int) = arrayOf(floatArrayOf(0f,0f), floatArrayOf(x.toFloat(),y.toFloat()))
        val turn = stroke(80,0) + floatArrayOf(80f, 80f)
        assertEquals("hspnz", InkStrokeSearch.code(listOf(stroke(80,0), stroke(0,80),
            stroke(-55,70), stroke(55,70), turn)))
    }
}
