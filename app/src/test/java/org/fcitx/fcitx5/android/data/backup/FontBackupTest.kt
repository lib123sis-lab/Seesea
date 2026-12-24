package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.junit.Assert.assertEquals
import org.junit.Test

class FontBackupTest {
    private val base = PortableAppearance(KeyboardFontFamily.Default, 100, emptyMap(), false, false, emptyMap())

    @Test fun retiredFacesRestoreDefault() {
        for (old in listOf("Sans", "Serif", "Monospace")) {
            val bytes = Json.encodeToString(base).replace("Default", old).encodeToByteArray()
            assertEquals(base, PortableAppearance.decode(bytes, emptySet()))
        }
    }

    @Test fun fontColorsRoundTrip() {
        for (face in listOf(KeyboardFontFamily.MiSans, KeyboardFontFamily.HarmonyOS)) {
            for (ink in listOf(0, -1, -16777216, 0xff216add.toInt())) {
                val state = base.copy(family = face, fontColor = ink)
                assertEquals(state, PortableAppearance.decode(Json.encodeToString(state).encodeToByteArray(), emptySet()))
            }
        }
    }
}
