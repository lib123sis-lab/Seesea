// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputMethodScopeTest {
    @Test fun doublePinyinIsOptIn() {
        val available = listOf("pinyin", "shuangpin", "keyboard-us")
        assertEquals(listOf("pinyin"), InputMethodScope.enabled(emptyList(), available))
        assertEquals(available, InputMethodScope.enabled(available, available))
    }

    @Test fun supportedEnginesStayInConfiguredOrderAndTableEnginesAreExcluded() {
        assertEquals(listOf("keyboard-us", "pinyin"), InputMethodScope.enabled(
            listOf("keyboard-us", "wbx", "pinyin", "zrm"),
            listOf("keyboard-us", "wbx", "pinyin", "zrm", "shuangpin")))
    }

    @Test fun legacyTableOnlyConfigurationFallsBackToPinyinWithoutLosingOtherData() {
        assertEquals(listOf("pinyin"), InputMethodScope.enabled(
            listOf("wbx", "zrm", "wbpy"), listOf("pinyin", "wbx", "zrm", "wbpy")))
    }

    @Test fun onlyPinyinAndEnglishCanBeActivatedAsFcitxModes() {
        assertTrue(InputMethodScope.isSupported("pinyin"))
        assertTrue(InputMethodScope.isSupported("keyboard-us"))
        assertFalse(InputMethodScope.isSupported("wbx"))
        assertFalse(InputMethodScope.isSupported("zrm"))
    }

    @Test fun productDefaultPutsPinyinAboveTheEnglishLayout() {
        assertEquals(
            listOf("pinyin", "keyboard-us"),
            InputMethodScope.withProductDefaultOrder(listOf("keyboard-us", "pinyin"))
        )
    }

    @Test fun productDefaultKeepsAnOrderTheUserAlreadyChose() {
        assertEquals(
            listOf("pinyin", "keyboard-us"),
            InputMethodScope.withProductDefaultOrder(listOf("pinyin", "keyboard-us"))
        )
        assertEquals(
            listOf("pinyin"),
            InputMethodScope.withProductDefaultOrder(listOf("pinyin"))
        )
    }
}
