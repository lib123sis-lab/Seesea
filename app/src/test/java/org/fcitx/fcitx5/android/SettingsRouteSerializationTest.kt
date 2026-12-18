package org.fcitx.fcitx5.android

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.junit.Assert.assertSame
import org.junit.Test

/** Typed Navigation resolves these serializers while constructing the real graph. */
class SettingsRouteSerializationTest {
    @Test fun newSettingsSectionRoutesRoundTrip() {
        assertSame(SettingsRoute.KeyboardOptions, Json.decodeFromString<SettingsRoute.KeyboardOptions>(Json.encodeToString(SettingsRoute.KeyboardOptions)))
        assertSame(SettingsRoute.HandwritingModels, Json.decodeFromString<SettingsRoute.HandwritingModels>(Json.encodeToString(SettingsRoute.HandwritingModels)))
    }
    @Test fun clipboardSyncRouteRoundTrips() {
        val encoded = Json.encodeToString(SettingsRoute.ClipboardSync)
        assertSame(SettingsRoute.ClipboardSync, Json.decodeFromString<SettingsRoute.ClipboardSync>(encoded))
    }
    @Test fun toolboxRouteRoundTrips() {
        assertSame(SettingsRoute.KeyboardLayout, Json.decodeFromString<SettingsRoute.KeyboardLayout>(Json.encodeToString(SettingsRoute.KeyboardLayout)))
    }
    @Test fun backupRestoreRouteRoundTrips() {
        assertSame(SettingsRoute.BackupRestore, Json.decodeFromString<SettingsRoute.BackupRestore>(Json.encodeToString(SettingsRoute.BackupRestore)))
    }
}
