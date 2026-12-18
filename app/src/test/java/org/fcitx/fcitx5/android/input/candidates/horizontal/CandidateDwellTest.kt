// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandidateDwellTest {
    @Test fun pageChangePenalizesOnlyTheDepartingWord() {
        val d = CandidateDwell()
        assertNull(d.observe(1, "ni", 0, "你", 0))
        assertNull(d.observe(1, "ni", 0, "你", 750))
        assertEquals("你", d.observe(1, "ni", 1, "泥", 800))
        assertNull(d.observe(1, "ni", 0, "你", 1599))
    }

    @Test fun refreshSessionAndQueryChangesInvalidateExposure() {
        val d = CandidateDwell()
        d.observe(1, "ni", 0, "你", 0)
        assertNull(d.observe(1, "ni", 0, "泥", 900))
        assertNull(d.observe(1, "ni", 1, "拟", 901))
        assertNull(d.observe(1, "na", 0, "拿", 2000))
        assertNull(d.observe(2, "na", 1, "哪", 3000))
        d.clear()
        assertNull(d.observe(2, "na", 0, "那", 4000))
    }
}
