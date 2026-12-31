// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.pm.ActivityInfo
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class InputWindowConfigurationTest {
    @Test fun onlyLiveGeometryAndPaletteChangesSkipTheLegacyRestart() {
        val rotation = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE
        assertTrue(InputWindowConfiguration.handledInPlace(0))
        assertTrue(InputWindowConfiguration.handledInPlace(rotation))
        assertTrue(InputWindowConfiguration.handledInPlace(rotation or ActivityInfo.CONFIG_UI_MODE))
        assertTrue(InputWindowConfiguration.handledInPlace(
            rotation or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT))
        for (extra in listOf(ActivityInfo.CONFIG_FONT_SCALE, ActivityInfo.CONFIG_DENSITY,
                ActivityInfo.CONFIG_LOCALE, ActivityInfo.CONFIG_KEYBOARD, -1)) {
            assertFalse(InputWindowConfiguration.handledInPlace(rotation or extra))
        }
    }

    @Test fun frameworkUsesTheSameGeometryPolicyWithoutRestartingTheEditor() {
        val xml = File("src/main/res/xml/input_method.xml").let {
            if (it.isFile) it else File("app", it.path)
        }
        val method = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).documentElement
        val changes = method.getAttribute("android:configChanges").split('|').toSet()
        assertEquals(setOf("orientation", "screenSize", "smallestScreenSize", "screenLayout", "uiMode"), changes)
    }

    @Test fun sdkDiffCanIncludePrivateWindowBoundsAsWellAsOrientation() {
        val windowBounds = 0x20000000
        val rotation = windowBounds or ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE
        assertTrue(InputWindowConfiguration.handledInPlace(rotation))
        assertTrue(InputWindowConfiguration.handledInPlace(windowBounds))
        assertFalse(InputWindowConfiguration.handledInPlace(rotation or ActivityInfo.CONFIG_DENSITY))
        assertFalse(InputWindowConfiguration.handledInPlace(rotation or ActivityInfo.CONFIG_KEYBOARD_HIDDEN))
        assertFalse(InputWindowConfiguration.handledInPlace(rotation or ActivityInfo.CONFIG_FONT_SCALE))
        assertFalse(InputWindowConfiguration.handledInPlace(rotation or 0x10000000))
    }

    private val binding = Any()
    private val view = Any()

    private fun owner(
        binding: Any = this.binding, keyboard: Any = view, session: Long = 1L,
        host: String = "example", field: Int = 101, type: Int = 1,
        options: Int = 6, cursor: Int = 0, key: Long = 7L, movement: Long = 8L
    ) = RotationRestart.Editor(binding, keyboard, session, host, field, type, options, cursor, key, movement)

    @Test fun rotationKeepsOneLiveFrameworkRestartOnly() {
        val pending = RotationRestart()
        assertFalse(pending.take(true, owner(), 91))
        pending.begin(owner(), 100)
        assertTrue(pending.armed)
        assertTrue(pending.take(true, owner(), 180))
        assertFalse(pending.armed)
        assertFalse(pending.take(true, owner(), 181))
    }

    @Test fun newEditorWithSameIdOrWindowCloseCannotInheritComposition() {
        val pending = RotationRestart()
        pending.begin(owner(), 100)
        assertFalse(pending.take(false, owner(), 125))
        assertFalse(pending.take(true, owner(), 150))
        pending.begin(owner(), 100)
        pending.clear()
        assertFalse(pending.take(true, owner(), 120))
    }

    @Test fun everyOwnerOrCaretChangeExpiresAnArmedRotation() {
        for (other in listOf(owner(binding = Any()), owner(keyboard = Any()), owner(session = 2),
                owner(host = "another"), owner(field = 102), owner(type = 2), owner(options = 3),
                owner(cursor = 9), owner(key = 8), owner(movement = 9), null)) {
            val pending = RotationRestart()
            pending.begin(owner(), 100)
            assertFalse(pending.take(true, other, 110))
            assertFalse(pending.take(true, owner(), 120))
        }
    }

    @Test fun absentFieldIdentityAndLateRestartsDoNotQualify() {
        val pending = RotationRestart()
        for (bad in listOf(owner(host = ""), owner(field = 0), owner(field = -1), owner(cursor = -1), null)) {
            pending.begin(bad, 100)
            assertFalse(pending.armed)
        }
        pending.begin(owner(), 100)
        assertFalse(pending.take(true, owner(), 1101))
        pending.begin(owner(), 100)
        assertFalse(pending.take(true, owner(), 99))
    }
}
