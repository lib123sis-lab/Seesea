// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ThemeStyleBackupTest {
    private val settings = mapOf(
        "glass:Moon" to 0, "glass:Saturn" to 1, "opacity:Moon" to 0, "opacity:Saturn" to 3,
        "primaryColorIndex:Moon" to 0,
        "tintColor0:Moon" to -1, "tintShade0:Moon" to 0, "tintRich0:Moon" to 0,
        "tintColor1:Moon" to -16777216, "tintShade1:Moon" to -100, "tintRich1:Moon" to 100,
    )
    private val state = PortableAppearance(KeyboardFontFamily.Default, 100, settings, false, false, emptyMap())

    @Test fun paletteAndGlassRoundTripIndependentlyForEachTheme() {
        assertEquals(settings, PortableAppearance.exportStyles(settings))
        assertEquals(state, PortableAppearance.decode(Json.encodeToString(state).encodeToByteArray(), emptySet()))
    }

    private fun PortableAppearance.withFields(fields: String): ByteArray {
        val data = Json.encodeToJsonElement(this).jsonObject
        return JsonObject(data + Json.parseToJsonElement(fields).jsonObject).toString().encodeToByteArray()
    }

    @Test fun legacyToolbarFieldsAreNotRestoredOrReexported() {
        val current = state.copy(fontColor = -123456, scale = 109)
        for (old in listOf(
            """{"toolbarBlur":37}""",
            """{"toolbarBlur":0,"toolbarBlurDefault":42,"toolbarBlurByTheme":{"Moon":0,"Saturn":100}}""",
            """{"toolbarBlur":"obsolete","toolbarBlurDefault":120,"toolbarBlurByTheme":{"../bad":-1}}"""
        )) {
            val restored = PortableAppearance.decode(current.withFields(old), emptySet())
            assertEquals(current, restored)
            assertFalse(Json.encodeToString(restored).contains("toolbarBlur"))
        }
    }

    @Test fun discardingRetiredFieldsStillRequiresValidFontsAndBackground() {
        val id = "a".repeat(64)
        val current = state.copy(background = true, family = KeyboardFontFamily.Imported,
            selected = id, fonts = mapOf(id to "toolbarBlur"))
        val old = current.withFields("""{"toolbarBlurDefault":50}""")
        assertEquals(current, PortableAppearance.decode(old, current.files()))
        assertThrows(IllegalArgumentException::class.java) { PortableAppearance.decode(old, emptySet()) }
    }

    @Test fun retiringToolbarFieldsDoesNotAllowOtherUnknownOrInvalidFields() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableAppearance.decode(state.withFields("""{"toolbarBlur":0,"unexpected":true}"""), emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortableAppearance.decode(state.copy(scale = 500).withFields("""{"toolbarBlur":0}"""), emptySet())
        }
    }

    @Test fun retiredOptionsAreDroppedWithoutLosingMotionOrInvalidatingAValidBackup() {
        val withMotion = settings + mapOf("waterMotion:Seine" to 1, "celestialMotion:Saturn" to 1)
        val current = state.copy(styles = withMotion)
        val old = state.copy(styles = withMotion + mapOf(
            "glassBlur:Saturn" to 67, "sceneryPhoto:Saturn" to 0, "sceneryPhoto:Seine" to 1
        ))
        assertEquals(withMotion, PortableAppearance.exportStyles(old.styles))
        assertEquals(current, PortableAppearance.decode(Json.encodeToString(old).encodeToByteArray(), emptySet()))
    }

    @Test fun gradientsAreIndependentAndOldBackupsNeedNoMotionKey() {
        val styles = settings + mapOf("gradientMotion:SaffronLight" to 0, "gradientMotion:SaffronDark" to 1)
        val current = state.copy(styles = styles)
        assertEquals(styles, PortableAppearance.exportStyles(styles))
        assertEquals(current, PortableAppearance.decode(Json.encodeToString(current).encodeToByteArray(), emptySet()))
        assertEquals(state, PortableAppearance.decode(Json.encodeToString(state).encodeToByteArray(), emptySet()))
        for (invalid in listOf("gradientMotion:Moon" to 0, "gradientMotion:RoseDark" to 2)) {
            assertThrows(IllegalArgumentException::class.java) { state.copy(styles = settings + invalid).checked() }
        }
    }

    @Test fun invalidAndIncompletePalettesAreRejectedOnImport() {
        for (entry in listOf("glass:Moon" to 2, "glassBlur:Saturn" to 101, "tintColor0:Moon" to 0,
            "primaryColorIndex:Moon" to -1, "primaryColorIndex:Moon" to 4,
            "primaryColorIndex:Moon" to 2, "primaryColorIndex:Saturn" to 0,
            "tintColor0:Moon" to -16777217, "tintShade1:Moon" to -101, "tintRich1:Moon" to 101,
            "tintColor4:Moon" to -1, "tintShade0:Saturn" to 0)) {
            assertThrows(IllegalArgumentException::class.java) { state.copy(styles = settings + entry).checked() }
        }
        assertThrows(IllegalArgumentException::class.java) { state.copy(styles = settings - "tintShade1:Moon").checked() }
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(styles = settings.filterKeys { !it.endsWith("0:Moon") }).checked()
        }
    }
}
