// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.data.theme.CustomThemeSerializer
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class BackupThemeMigrationTest {
    @get:Rule val temp = TemporaryFolder()
    private val name = "7ca9d4f2-03b2-4bbf-b259-182e94272acb"
    private fun json(background: Boolean = true): JsonObject {
        val theme = if (background) ThemePreset.TransparentDark.deriveCustomBackground(name,
            croppedBackgroundImage = "/storage/old-phone/theme/$name-cropped.png",
            originBackgroundImage = "/storage/old-phone/theme/$name-src")
        else ThemePreset.PixelLight.deriveCustomNoBackground(name)
        return Json.parseToJsonElement(Json.encodeToString(CustomThemeSerializer, theme)).jsonObject
    }
    private fun backup(json: JsonObject, imageNames: List<String> = listOf("$name-src", "$name-cropped.png"), filename: String = "$name.json"): InspectedBackup {
        val files = mutableListOf(BackupSource(BackupRoot.THEMES, filename, temp.newFile().apply { writeText(json.toString()) }))
        val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aB9sAAAAASUVORK5CYII=")
        for (image in imageNames) files.add(BackupSource(BackupRoot.THEMES, image, temp.newFile().apply { writeBytes(png) }))
        val bytes = ByteArrayOutputStream().also { BackupArchive.write(it,
            BackupMetadata("org.example.ime", "test", 382, 1000), setOf(BackupModule.SETTINGS), files) }.toByteArray()
        val stage = temp.newFolder()
        ZipInputStream(bytes.inputStream()).use { SafeZipExtractor.extract(it, stage) }
        return BackupArchive.inspect(stage, "org.example.ime")
    }
    private fun dimensions(file: File): BackupThemeMigration.ImageInfo {
        assertTrue(file.isFile)
        return BackupThemeMigration.ImageInfo(1, 1, "image/png")
    }
    @Test fun relocatesOldAbsolutePathsAndPlansWithoutWritingDestination() {
        val destination = File(temp.root, "new-theme-directory")
        val result = BackupThemeMigration.plan(backup(json()), destination, emptySet(), ::dimensions).single()
        assertEquals(name, result.name)
        assertEquals("$name.json", result.jsonFileName)
        assertEquals(2, result.images.size)
        val restored = Json.parseToJsonElement(result.jsonBytes.toString(Charsets.UTF_8)).jsonObject
        val background = restored.getValue("backgroundImage").jsonObject
        for (key in listOf("srcFilePath", "croppedFilePath")) {
            val path = File(background.getValue(key).jsonPrimitive.content)
            assertEquals(destination.canonicalFile, path.parentFile)
            assertTrue(path.name in result.images)
            assertFalse(path.exists())
        }
        assertFalse(destination.exists())
    }
    @Test fun restoreKeepsTitleOutOfPathsAndPreservesId() {
        val title = "山 / 海 · 旅行"
        val input = JsonObject(json() + ("displayName" to JsonPrimitive(title)))
        val plan = BackupThemeMigration.plan(backup(input), temp.root, emptySet(), ::dimensions).single()
        assertEquals("$name.json", plan.jsonFileName)
        val restored = Json.decodeFromString(CustomThemeSerializer, plan.jsonBytes.decodeToString())
        assertEquals(name, restored.name)
        assertEquals(title, restored.displayName)
        val background = requireNotNull(restored.backgroundImage)
        val leaves = setOf(File(background.croppedFilePath).name, File(background.srcFilePath).name)
        assertEquals(2, leaves.size)
        assertEquals(leaves, plan.images.keys)
        for ((leaf, image) in plan.images) {
            val suffix = image.source.name.removePrefix(name)
            assertTrue(suffix in setOf("-cropped.png", "-src"))
            assertEquals("$name-restore-${image.sha256}$suffix", leaf)
        }
    }

    @Test fun pngOriginalIsRetainedOrRecoveredFromOwnCropOnly() {
        val original = json()
        val bg = original.getValue("backgroundImage").jsonObject
        val png = JsonObject(original + ("backgroundImage" to JsonObject(bg + mapOf(
            "srcFilePath" to JsonPrimitive("/old/$name-src.png"), "cropRotation" to JsonPrimitive(90)))))
        for (present in listOf(false, true)) {
            val files = listOf("$name-cropped.png") + if (present) listOf("$name-src.png") else emptyList()
            val plan = BackupThemeMigration.plan(backup(png, files), temp.root, emptySet(), ::dimensions).single()
            assertEquals(2, plan.images.size)
            val source = plan.images.entries.single { it.key.endsWith("-src") }.value.source
            assertEquals(if (present) "$name-src.png" else "$name-cropped.png", source.name)
            val result = Json.parseToJsonElement(plan.jsonBytes.decodeToString()).jsonObject["backgroundImage"]!!.jsonObject
            if (!present) {
                assertEquals(JsonNull, result["cropRect"])
                assertEquals(0, result["cropRotation"]!!.jsonPrimitive.int)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupThemeMigration.plan(backup(png, listOf("other-cropped.png")), temp.root, emptySet(), ::dimensions)
        }
    }

    @Test fun onlyKnownDebugAndReleasePackagesAreInterchangeable() {
        val id = "org.fcitx.fcitx5.android"
        assertTrue(BackupSchema.compatiblePackage("$id.debug", "seesea.ime"))
        assertTrue(BackupSchema.compatiblePackage(id, "seesea.ime"))
        assertTrue(BackupSchema.compatiblePackage("seesea.ime.debug", "seesea.ime"))
        assertFalse(BackupSchema.compatiblePackage("seesea.ime.fake", "seesea.ime"))
        assertTrue(BackupSchema.compatiblePackage("$id.debug", id))
        assertTrue(BackupSchema.compatiblePackage(id, "$id.debug"))
        assertFalse(BackupSchema.compatiblePackage("$id.fake", id))
        assertFalse(BackupSchema.compatiblePackage("org.example.debug", "org.example"))
    }

    private fun video(start: Long = 0, end: Long = 0, duration: Long = 0, loop: Boolean = true): JsonObject {
        val original = json()
        val bg = original.getValue("backgroundImage").jsonObject
        return JsonObject(original + ("backgroundImage" to JsonObject(bg + buildJsonObject {
            put("videoLoop", loop)
            if (start != 0L) put("videoStartMs", start)
            if (end != 0L) put("videoEndMs", end)
            if (duration != 0L) put("videoDurationMs", duration)
        })))
    }

    // The JVM fixture supplies metadata instead of calling Android media decoders.
    private val clipInfo = BackupThemeMigration.VideoInfo(1920, 1080, "video/mp4", 9000L)

    @Test fun retainsLoopMetadataWhenRelocatingPosterAndSource() {
        for ((start, end, duration) in listOf(Triple(0L, 0L, 0L), Triple(300L, 0L, 9000L), Triple(300L, 4500L, 9000L))) {
            val inspected = backup(video(start, end, duration))
            val planned = BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet(), { poster ->
                assertEquals("$name-cropped.png", poster.name)
                dimensions(poster)
            }) { file ->
                assertEquals("$name-src", file.name)
                clipInfo
            }.single()
            val restored = Json.decodeFromString(CustomThemeSerializer, planned.jsonBytes.toString(Charsets.UTF_8))
            val clip = requireNotNull(restored.backgroundImage)
            assertTrue(clip.videoLoop)
            assertEquals(start, clip.videoStartMs)
            assertEquals(end, clip.videoEndMs)
            assertEquals(9000L, clip.videoDurationMs)
            assertTrue(File(clip.srcFilePath).name in planned.images)
            assertTrue(File(clip.croppedFilePath).name in planned.images)
        }
        assertFalse(requireNotNull(Json.decodeFromJsonElement(CustomThemeSerializer, json()).backgroundImage).videoLoop)
    }

    @Test fun rejectsInvalidLoopMetadataAndFalseVideoDeclarations() {
        for (bad in listOf(video(-1), video(300, 300), video(301, 300), video(8000, 8100),
            video(9000), video(end = 9100), video(duration = 10000), video(duration = -1),
            video(loop = false, start = 10))) {
            val inspected = backup(bad)
            assertThrows(IllegalArgumentException::class.java) {
                BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet(), ::dimensions) { clipInfo }
            }
        }
        val inspected = backup(video())
        for (bad in listOf(clipInfo.copy(mime = "audio/mp4"), clipInfo.copy(mime = "image/png"),
            clipInfo.copy(width = 9000), clipInfo.copy(durationMs = 0L), clipInfo.copy(durationMs = Long.MAX_VALUE))) {
            assertThrows(IllegalArgumentException::class.java) {
                BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet(), ::dimensions) { bad }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet(), {
                dimensions(it).copy(mime = "image/jpeg")
            }) { clipInfo }
        }
    }

    @Test fun missingOrCrossThemeImageReferencesCannotProduceAPlan() {
        try { BackupThemeMigration.plan(backup(json(), listOf("$name-src")), temp.newFolder(), emptySet(), ::dimensions); fail("missing") }
        catch (_: IllegalArgumentException) { }
        val original = json(); val bg = original.getValue("backgroundImage").jsonObject
        val changed = JsonObject(original + ("backgroundImage" to JsonObject(bg + ("srcFilePath" to JsonPrimitive("/old/other-src")))))
        try { BackupThemeMigration.plan(backup(changed), temp.newFolder(), emptySet(), ::dimensions); fail("cross theme") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun validatesDimensionsAndFormatWithoutCallingAFullBitmapDecoder() {
        val inspected = backup(json())
        for (bad in listOf(BackupThemeMigration.ImageInfo(0, 1, "image/png"),
            BackupThemeMigration.ImageInfo(8192, 8192, "image/png"), BackupThemeMigration.ImageInfo(1, 1, "image/gif"))) {
            try { BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet()) { bad }; fail("bad image metadata") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun preservesExistingCropCoordinatesDuringSchemaMigration() {
        val rect = buildJsonObject { put("left", 0); put("top", 0); put("right", 1); put("bottom", 1) }
        val original = json(); val bg = original.getValue("backgroundImage").jsonObject
        val old = JsonObject(original + ("backgroundImage" to JsonObject(bg + ("cropRect" to rect))) - "candidateTextColor" - "candidateLabelColor" - "candidateCommentColor" + ("version" to JsonPrimitive("2.0")))
        val result = BackupThemeMigration.plan(backup(old), temp.newFolder(), emptySet(), ::dimensions).single()
        val restored = Json.parseToJsonElement(result.jsonBytes.toString(Charsets.UTF_8)).jsonObject
        assertEquals(rect, restored.getValue("backgroundImage").jsonObject["cropRect"])
        assertEquals("2.1", restored.getValue("version").jsonPrimitive.content)
        assertEquals(restored["keyTextColor"], restored["candidateTextColor"])
    }
    @Test fun plainColorThemeDoesNotRequireImagesAndCannotShadowBuiltinOrAnotherFilename() {
        val inspected = backup(json(false), emptyList())
        assertTrue(BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet()) { error("no images") }.single().images.isEmpty())
        try { BackupThemeMigration.plan(inspected, temp.newFolder(), setOf(name), ::dimensions); fail("builtin clash") }
        catch (_: IllegalArgumentException) { }
        try { BackupThemeMigration.plan(backup(json(false), emptyList(), "different.json"), temp.newFolder(), emptySet(), ::dimensions); fail("filename mismatch") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun invalidCropCoordinatesAndSourceTamperingAreRejected() {
        val original = json(); val bg = original.getValue("backgroundImage").jsonObject
        val invalid = JsonObject(original + ("backgroundImage" to JsonObject(bg + ("cropRect" to buildJsonObject {
            put("left", -1); put("top", 0); put("right", 1); put("bottom", 1)
        }))))
        try { BackupThemeMigration.plan(backup(invalid), temp.newFolder(), emptySet(), ::dimensions); fail("invalid rect") }
        catch (_: IllegalArgumentException) { }
        val inspected = backup(json()); inspected.files.getValue("entries/themes/$name-src").writeText("tampered")
        try { BackupThemeMigration.plan(inspected, temp.newFolder(), emptySet(), ::dimensions); fail("tampering") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun migratedThemeCanBeBackedUpAndRelocatedAgainWithoutLosingImageIdentity() {
        val first = BackupThemeMigration.plan(backup(json()), temp.newFolder(), emptySet(), ::dimensions).single()
        val jsonFile = temp.newFile().apply { writeBytes(first.jsonBytes) }
        val sources = listOf(BackupSource(BackupRoot.THEMES, first.jsonFileName, jsonFile)) +
            first.images.map { (leaf, payload) ->
                assertEquals(payload.source.length(), payload.bytes)
                assertTrue(leaf.contains(payload.sha256))
                BackupSource(BackupRoot.THEMES, leaf, payload.source)
            }
        val bytes = ByteArrayOutputStream().also { BackupArchive.write(it,
            BackupMetadata("org.example.ime", "test", 382, 1000), setOf(BackupModule.SETTINGS), sources) }.toByteArray()
        val stage = temp.newFolder()
        ZipInputStream(bytes.inputStream()).use { SafeZipExtractor.extract(it, stage) }
        val second = BackupThemeMigration.plan(BackupArchive.inspect(stage, "org.example.ime"),
            temp.newFolder(), emptySet(), ::dimensions).single()
        assertEquals(first.name, second.name)
        assertEquals(first.images.keys, second.images.keys)
        assertEquals(first.images.values.map { it.sha256 }.toSet(), second.images.values.map { it.sha256 }.toSet())
    }
}
