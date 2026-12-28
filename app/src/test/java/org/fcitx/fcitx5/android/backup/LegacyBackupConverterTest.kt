// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream
import java.nio.file.Files
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.theme.CustomThemeSerializer
import org.fcitx.fcitx5.android.data.theme.ThemePreset

class LegacyBackupConverterTest {
    @get:Rule val temp = TemporaryFolder()
    private val pkg = "org.example.ime"
    private val allowed = mapOf("default" to setOf("haptic", "count"), "input-toolbar" to setOf("hidden"))
    private fun put(root: File, path: String, text: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun legacy(): File = temp.newFolder().also { root ->
        put(root, "metadata.json", """{"packageName":"$pkg","versionCode":322,"versionName":"0.5.6","exportTime":1000}""")
        put(root, "external/data/pinyin/customphrase", "kbky,1=可不可以")
        put(root, "external/data/pinyin/user.dict", "synthetic-opaque-learning")
        put(root, "external/data/pinyin/dictionaries/personal.dict.disable", "synthetic-imported-dictionary")
        put(root, "external/data/pinyin/dictionaries/optional-download-pack.dict", "synthetic-public-pack")
        put(root, "external/config/config", "[Hotkey]\nEnumerateSkipFirst=True\nUnknown=skip\n")
        put(root, "external/config/profile", "legacy-device")
        put(root, "external/data/pinyin/sp.dat", "legacy-profile")
        put(root, "shared_prefs/${pkg}_preferences.xml", """<map><boolean name="haptic" value="true"/><int name="count" value="42"/><string name="api_key">synthetic-private-key</string></map>""")
        put(root, "shared_prefs/input-toolbar.xml", """<map><set name="hidden"><string>Voice</string></set><string name="identity">synthetic-pairing</string></map>""")
        put(root, "shared_prefs/unrelated-credentials.xml", "not XML, must never be read")
        put(root, "databases/clbdb", "synthetic-private-clipboard")
        put(root, "external/models/model.bin", "synthetic-large-resource")
        put(root, "external/recordings/private.wav", "synthetic-private-audio")
    }
    private fun inspect(archive: File): InspectedBackup {
        val stage = temp.newFolder()
        ZipInputStream(archive.inputStream()).use { SafeZipExtractor.extract(it, stage) }
        return BackupArchive.inspect(stage, pkg)
    }
    @Test fun contentOnlyPreservesLearningAndFixedPhraseButExcludesPrivateAndPublicResources() {
        val root = legacy(); val original = File(root, "external/data/pinyin/customphrase").readBytes()
        val cache = temp.newFolder()
        val converted = LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed)
        val result = inspect(converted.archive)
        assertEquals(setOf("entries/pinyin-user/customphrase", "entries/pinyin-user/user.dict",
            "entries/user-dictionaries/personal.dict.disable"), result.files.keys)
        assertEquals("kbky,1=可不可以", result.files.getValue("entries/pinyin-user/customphrase").readText())
        assertArrayEquals(original, File(root, "external/data/pinyin/customphrase").readBytes())
        assertEquals(322L, result.manifest.metadata.versionCode)
        assertEquals(1000L, result.manifest.metadata.exportedAt)
        assertTrue(converted.warnings.any { it.contains("原始SHA256") })
        converted.close(); assertTrue(cache.list()!!.isEmpty()); assertTrue(File(root, "databases/clbdb").exists())
    }
    @Test fun settingsOnlyConvertsTypedAllowedValuesAndNeverCopiesAnEntirePreferenceStore() {
        val converted = LegacyBackupConverter.prepare(legacy(), temp.newFolder(), pkg, setOf(BackupModule.SETTINGS), allowed)
        val result = inspect(converted.archive)
        assertEquals(setOf("entries/config/config", "entries/preferences/values.json"), result.files.keys)
        assertEquals("[Hotkey]\nEnumerateSkipFirst=True", result.files.getValue("entries/config/config").readText().trim())
        val values = BackupPreferenceValues.decode(result.files.getValue("entries/preferences/values.json").readBytes(), allowed)
        assertEquals(mapOf("haptic" to true, "count" to 42), values["default"])
        assertEquals(mapOf("hidden" to setOf("Voice")), values["input-toolbar"])
        assertFalse(result.files.values.joinToString { it.readText() }.contains("synthetic-private"))
        converted.close()
    }
    @Test fun conversionIsIndependentOfOriginalStagingAndCleanupCannotRemoveOriginal() {
        val root = legacy(); val cache = temp.newFolder()
        val converted = LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed)
        val original = File(root, "external/data/pinyin/customphrase"); original.writeText("changed after conversion")
        assertEquals("kbky,1=可不可以", inspect(converted.archive).files.getValue("entries/pinyin-user/customphrase").readText())
        converted.close(); converted.close()
        assertEquals("changed after conversion", original.readText())
    }
    @Test fun rejectsWrongPackageAmbiguousFormatAndUnavailableResourceInventory() {
        val root = legacy(); val cache = temp.newFolder()
        try { LegacyBackupConverter.prepare(root, cache, "org.other.ime", setOf(BackupModule.USER_CONTENT), allowed); fail("package") }
        catch (_: IllegalArgumentException) { }
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.RESOURCES), allowed); fail("no legacy inventory") }
        catch (_: IllegalArgumentException) { }
        put(root, "manifest.json", "{}")
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed); fail("ambiguous") }
        catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun malformedPreferencesBlockOnlyTheSelectedSettingsModuleAndLeaveNoPartialArchive() {
        val root = legacy(); val cache = temp.newFolder()
        put(root, "shared_prefs/${pkg}_preferences.xml", "invalid-private-xml")
        val content = LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed)
        content.close()
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.SETTINGS), allowed); fail("bad XML") }
        catch (e: IllegalArgumentException) { assertFalse(e.message!!.contains("private-xml")) }
        assertTrue(cache.list()!!.isEmpty()); assertTrue(File(root, "metadata.json").exists())
    }
    @Test fun cancellationCleansOnlyOwnedOutputAndRetainsOriginalBackup() {
        val root = legacy(); val cache = temp.newFolder(); var checks = 0
        try {
            LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed) {
                if (++checks == 2) throw CancellationException("synthetic cancellation")
            }
            fail("cancel")
        } catch (_: CancellationException) { assertEquals(2, checks) }
        assertTrue(cache.list()!!.isEmpty()); assertTrue(File(root, "metadata.json").isFile)
    }
    @Test fun rejectsUnsafeStoreNamesAndOutputCacheInsideOriginalStaging() {
        val root = legacy(); val cache = temp.newFolder()
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.SETTINGS), mapOf("../escape" to setOf("x"))); fail("store") }
        catch (_: IllegalArgumentException) { }
        val inside = File(root, "cache").apply { mkdir() }
        try { LegacyBackupConverter.prepare(root, inside, pkg, setOf(BackupModule.USER_CONTENT), allowed); fail("nested cache") }
        catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty()); assertTrue(inside.list()!!.isEmpty())
    }
    @Test fun rejectsMissingOrOversizedMetadataAndNeverGuessesTheVersion() {
        val root = legacy(); val cache = temp.newFolder()
        val metadata = File(root, "metadata.json"); assertTrue(metadata.delete())
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed); fail("missing metadata") }
        catch (_: IllegalArgumentException) { }
        metadata.writeText("x".repeat(65537))
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed); fail("oversized metadata") }
        catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun rejectsAnExternalRootThatIsAFileInsteadOfProducingAnEmptySuccessfulBackup() {
        val root = legacy(); val cache = temp.newFolder()
        assertTrue(File(root, "external").renameTo(File(root, "original-external")))
        put(root, "external", "not a directory")
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed); fail("external root is not a directory") }
        catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun linkedExternalRootCannotReadOutsideTheIsolatedLegacyArchive() {
        assumeFalse("Requires Linux symlink support; Windows privilege not requested", System.getProperty("os.name", "").startsWith("Windows"))
        val root = legacy(); val outside = temp.newFolder(); val cache = temp.newFolder()
        assertTrue(File(root, "external").renameTo(File(root, "original-external")))
        val privateFile = put(outside, "data/pinyin/customphrase", "synthetic outside data")
        Files.createSymbolicLink(File(root, "external").toPath(), outside.toPath())
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed); fail("linked root") }
        catch (_: IllegalArgumentException) { }
        assertEquals("synthetic outside data", privateFile.readText()); assertTrue(cache.list()!!.isEmpty())
    }
    @Test fun convertedThemeFeedsTheRealPathMigrationWithoutChangingOriginalFiles() {
        val root = legacy()
        val theme = ThemePreset.TransparentDark.deriveCustomBackground("fixture", "/storage/old/theme/fixture-cropped.png", "/storage/old/theme/fixture-src")
        val original = put(root, "external/theme/fixture.json", Json.encodeToString(CustomThemeSerializer, theme))
        val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aB9sAAAAASUVORK5CYII=")
        for (leaf in listOf("fixture-src", "fixture-cropped.png")) put(root, "external/theme/$leaf", "").writeBytes(png)
        val converted = LegacyBackupConverter.prepare(root, temp.newFolder(), pkg, setOf(BackupModule.SETTINGS), allowed)
        val destination = File(temp.root, "new-theme-root")
        val plan = BackupThemeMigration.plan(inspect(converted.archive), destination, emptySet()) {
            BackupThemeMigration.ImageInfo(1, 1, "image/png")
        }.single()
        assertEquals("fixture", plan.name); assertEquals(2, plan.images.size)
        assertFalse(plan.jsonBytes.toString(Charsets.UTF_8).contains("/storage/old"))
        assertTrue(original.readText().contains("/storage/old")); assertFalse(destination.exists())
        converted.close()
    }
    @Test fun invalidPreferenceRootBlocksSettingsButDoesNotBreakContentOnlyConversion() {
        val root = legacy(); val cache = temp.newFolder()
        assertTrue(File(root, "shared_prefs").renameTo(File(root, "original-preferences")))
        put(root, "shared_prefs", "not a directory")
        val content = LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.USER_CONTENT), allowed)
        content.close()
        try { LegacyBackupConverter.prepare(root, cache, pkg, setOf(BackupModule.SETTINGS), allowed); fail("preference root is not a directory") }
        catch (_: IllegalArgumentException) { }
        assertTrue(cache.list()!!.isEmpty()); assertEquals("not a directory", File(root, "shared_prefs").readText())
    }
}
