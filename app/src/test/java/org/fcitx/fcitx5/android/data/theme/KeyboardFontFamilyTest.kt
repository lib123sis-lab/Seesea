package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardFontFamilyTest {
    @Test fun mapsOnlyToBuiltInAndroidFamiliesAndDefaultIsUnchanged() {
        assertNull(KeyboardFontFamily.Default.systemFamily)
        assertEquals("sans-serif", KeyboardFontFamily.Sans.systemFamily)
        assertEquals("serif", KeyboardFontFamily.Serif.systemFamily)
        assertEquals("monospace", KeyboardFontFamily.Monospace.systemFamily)
    }
}
