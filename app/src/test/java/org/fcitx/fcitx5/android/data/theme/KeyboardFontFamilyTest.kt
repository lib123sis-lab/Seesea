package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardFontFamilyTest {
    @Test fun onlyBundledAndImportedFacesOverrideDefault() {
        assertNull(KeyboardFontFamily.Default.assetName)
        assertEquals(listOf("Default", "WenKai", "NotoSerif", "Imported", "MiSans", "HarmonyOS"),
            KeyboardFontFamily.values().map { it.name })
        assertEquals("fonts/MiSans-Regular.ttf", KeyboardFontFamily.MiSans.assetName)
        assertEquals("fonts/HarmonyOS_SansSC_Regular.ttf", KeyboardFontFamily.HarmonyOS.assetName)
    }
}
