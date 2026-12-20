// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Test

class StripQueryFrameTest {
    @Test fun rapidPrefixesCoalesceInEitherEventOrder() {
        for (code in listOf("womingtianqushangban", "woxiangshuijiao", "wbmb", "cljs", "yigebuluo", "tingqingchunde")) {
            val gate = StripQueryFrame()
            val seen = mutableListOf<String>()
            for (i in 1..code.length) {
                gate.candidates()
                gate.panel(code.take(i))
                gate.candidates()
            }
            repeat(3) { gate.flush(code, { seen += "name-$it" }, { seen += it }) }
            assertEquals(listOf("name-$code", code), seen)
            gate.candidates()
            gate.flush(code, { error("names repeated") }, { seen += it })
            assertEquals(3, seen.size)
        }
    }

    @Test fun editorChangeAndReentrantEvents() {
        val gate = StripQueryFrame()
        gate.panel("wo")
        gate.reset()
        gate.flush("ni", { error("old name") }, { error("old code") })
        gate.panel("ni hao")
        val seen = mutableListOf<String>()
        gate.flush("nihao", { seen += it; gate.candidates() }, { seen += it })
        gate.flush("nihao", { error("old name") }, { seen += it })
        assertEquals(listOf("ni hao", "nihao", "nihao"), seen)
    }
}
