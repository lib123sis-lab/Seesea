// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin

import org.junit.Assert.assertEquals
import org.junit.Test

class LegacySymbolPinsTest {
    private val old = "shuangyinhao,1=“”\nsyh,1=“”\ngantanhao,1=！\ngth,1=！\n"

    @Test fun removesOnlyOldDefaultsAndPreservesPersonalSymbols() {
        val personal = "test,1=！\r\n# user\nsyh,2=双引号"
        assertEquals(personal, LegacySymbolPins.cleaned(old + personal))
        assertEquals("", LegacySymbolPins.cleaned(old))
        assertEquals(personal, LegacySymbolPins.cleaned(personal))
    }

    @Test fun leavesAmbiguousOrEditedPinsAlone() {
        for (input in listOf("gth,1=！\n", old.replace("syh,1", "syh,2"), old + "gth,1=！\n")) {
            assertEquals(input, LegacySymbolPins.cleaned(input))
        }
    }
}
