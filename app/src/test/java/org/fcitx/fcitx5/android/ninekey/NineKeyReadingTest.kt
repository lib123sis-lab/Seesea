/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #2: split initials must be derived from a candidate's full reading, not its first syllable. */
class NineKeyReadingTest {

    @Test
    fun wordInitialsUseEverySyllable() {
        assertEquals("qq", NineKeyReading.initials("qiao'qian"))
        assertEquals("mr", NineKeyReading.initials("mei ren"))
        assertEquals("bhy", NineKeyReading.initials("bu'hao'yong"))
    }

    @Test
    fun singleSyllableAndEmptyReadings() {
        assertEquals("m", NineKeyReading.initials("mo"))
        assertNull(NineKeyReading.initials(""))
        assertNull(NineKeyReading.initials(null))
    }

    @Test
    fun firstSyllableKeepsSeparatorStyle() {
        assertEquals("qiao", NineKeyReading.firstSyllable("qiao'qian"))
        assertEquals("mei", NineKeyReading.firstSyllable("mei ren"))
        assertNull(NineKeyReading.firstSyllable("   "))
    }
}
