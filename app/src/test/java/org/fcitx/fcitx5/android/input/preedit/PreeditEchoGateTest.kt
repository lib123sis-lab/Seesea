/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreeditEchoGateTest {

    @Test
    fun dropsTheSpacedSpellingOfTheCommittedComposition() {
        PreeditEchoGate.recordAll(listOf("nibushi"))
        assertTrue(PreeditEchoGate.shouldDrop("ni bu shi"))
        PreeditEchoGate.clear()
    }

    @Test
    fun dropsAnExactNineKeyEcho() {
        PreeditEchoGate.recordAll(listOf("xuancheng"))
        assertTrue(PreeditEchoGate.shouldDrop("xuancheng"))
        PreeditEchoGate.clear()
    }

    @Test
    fun aNewKeystrokePassesThroughAndDisarms() {
        PreeditEchoGate.recordAll(listOf("baochi"))
        assertTrue(PreeditEchoGate.shouldDrop("bao chi"))
        assertFalse(PreeditEchoGate.shouldDrop("baoc"))
        // 已经解除：同一条旧回显再来也不该被吞。
        assertFalse(PreeditEchoGate.shouldDrop("baochi"))
        PreeditEchoGate.clear()
    }

    @Test
    fun emptyPreeditNeverMatches() {
        PreeditEchoGate.recordAll(listOf("chia"))
        assertFalse(PreeditEchoGate.shouldDrop(""))
        PreeditEchoGate.clear()
    }

    @Test
    fun toneMarkedEchoStillMatches() {
        PreeditEchoGate.recordAll(listOf("butong"))
        assertTrue(PreeditEchoGate.shouldDrop("bù tóng"))
        PreeditEchoGate.clear()
    }

    @Test
    fun nullEntriesAreIgnored() {
        PreeditEchoGate.recordAll(listOf(null, "", "lirus"))
        assertTrue(PreeditEchoGate.shouldDrop("li ru s"))
        PreeditEchoGate.clear()
    }
}
