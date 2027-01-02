// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.dict.*
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PortableBackupTest {
    @get:Rule val files = TemporaryFolder()
    private val metadata = BackupMetadata("org.example.keyboard", "0.69", 69L, 42L)
    private val state = PortableAppearance(KeyboardFontFamily.Default, 115,
        mapOf("photoMotion:夏日" to 1, "waterMotion:Seine" to 1,
            "waterMotion:Thames" to 1, "celestialMotion:Earth" to 1, "celestialMotion:Halley" to 1, "celestialMotion:Aquarius" to 1, "tone:夏日" to -100, "tone:山" to 100, "blur:山" to 42, "opacity:海" to 35,
            "roundness:雪" to 0, "photoBlur:雪" to 99, "brightness:海" to 0, "brightness:雪" to 39,
            "brightness:Moon" to 100, "brightness:Sun" to 150), true, true, emptyMap())

    @Test fun retiredSceneryAndGradientFieldsDoNotDisplaceCurrentAppearance() {
        val retired = mapOf(
            "waterMotion:Guilin" to 1, "waterMotion:Erhai" to 1, "opacity:Paris" to 35,
            "brightness:Jinhua" to 130, "photoMotion:Sanxia" to 1, "tone:Pantheon" to 10,
            "roundness:Nantaihang" to 20, "waterMotion:Hutiaoxia" to 1,
            "gradientMotion:AuroraDark" to 1, "opacity:DawnMistLight" to 0
        )
        val legacy = state.copy(styles = state.styles + retired)
        val bytes = Json.encodeToString(legacy).toByteArray()
        assertEquals(state, PortableAppearance.decode(bytes, state.files()))
    }

    @Test fun libraryAcceptsLargeAndNumerousSegments() {
        val mib = 1024L * 1024
        DictionaryPacks.validateSizes(listOf(192 * mib, 192 * mib, 128 * mib))
        DictionaryPacks.validateSizes(List(129) { 193 * mib })
        for (sizes in listOf(listOf(0L), listOf(Long.MAX_VALUE))) {
            assertThrows(IllegalArgumentException::class.java) { DictionaryPacks.validateSizes(sizes) }
        }
    }

    @Test fun faceSuggestionIsAnOptionalBooleanInputControl() {
        val key = org.fcitx.fcitx5.android.input.InputToolPreferences.EMOJI_RECOMMEND
        assertTrue(BackupTypingControls.hasInput(mapOf(key to false)))
        assertFalse(BackupTypingControls.hasInput(emptyMap()))
        val rules = mapOf(BackupTypingControls.STORE to BackupTypingControls.rules)
        val encoded = BackupPreferenceValues.encode(
            mapOf(BackupTypingControls.STORE to mapOf(key to false)), rules.mapValues { it.value.keys })
        val values = BackupPreferenceRules.decode(encoded, rules)
        assertEquals(false, values.getValue(BackupTypingControls.STORE)[key])
    }

    private class Storage(var raw: String? = null) : UserDictStorage {
        override fun read() = raw
        override fun write(payload: String) { raw = payload }
    }

    @Test fun zipIncludesPersonalPairsTranslationsBatchesAndIndexedPacks() {
        val storage = Storage()
        val original = UserDictStore(storage)
        original.add("手动词").getOrThrow()
        original.add("海".repeat(80), "hai", translation = "sea", position = 99).getOrThrow()
        val row = UserDictEntry("西湖", "xihu", position = 3)
        original.importEntries(listOf(row), "A")
        original.importEntries(listOf(row), "B")
        val dictionary = requireNotNull(storage.raw)
        assertTrue(PortableDictionary.validate(dictionary))
        val pack = files.newFile("a".repeat(32) + ".dpack")
        DictionaryPack.build(pack, "浙江") { emit -> emit(row) }
        val cache = files.newFolder()
        BackupExportPreparation.prepare(files.newFolder(), cache, metadata, setOf(BackupModule.USER_CONTENT),
            { error("settings not selected") }, { error("inventory not selected") },
            dictionary = { dictionary.toByteArray() }, packs = { listOf(pack) }).use { export ->
            BackupImportPreparation.prepare(export.archive.inputStream(), cache, metadata.applicationId).use { session ->
                val inspected = session.reinspect()
                val restored = UserDictStore(Storage(AndroidPortableBackup.readDictionary(inspected)))
                assertEquals(original.entries(), restored.entries())
                assertEquals(original.importBatches(), restored.importBatches())
                val batches = restored.importBatches()
                assertEquals(2, batches.size)
                restored.removeBatch(batches.first().id)
                assertEquals(row, restored.find(row.word, row.code))
                assertArrayEquals(pack.readBytes(), AndroidPortableBackup.readPacks(inspected).single().readBytes())
            }
        }
        assertTrue(cache.list().orEmpty().isEmpty())
    }

    @Test fun settingsRoundTripIncludesBackgroundAndContentAddressedFont() {
        val font = files.newFile().apply { writeText("OTTO") }
        val hash = BackupArchive.hash(font, 128).second
        val background = files.newFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val appearance = state.copy(family = KeyboardFontFamily.Imported, fonts = mapOf(hash to "测试"), selected = hash)
        val assets = listOf(BackupSource(BackupRoot.APPEARANCE, "$hash.font", font),
            BackupSource(BackupRoot.APPEARANCE, PortableAppearance.BACKGROUND, background))
        val cache = files.newFolder()
        BackupExportPreparation.prepare(files.newFolder(), cache, metadata, setOf(BackupModule.SETTINGS),
            { "{}".toByteArray() }, { error("unused") }, dictionary = { error("not selected") },
            appearance = { Json.encodeToString(appearance).toByteArray() to assets }).use { export ->
            BackupImportPreparation.prepare(export.archive.inputStream(), cache, metadata.applicationId).use { session ->
                val contents = session.reinspect().files
                val bytes = contents.getValue("entries/appearance/appearance.json").readBytes()
                assertEquals(appearance, PortableAppearance.decode(bytes, assets.map { it.path }.toSet()))
                assertArrayEquals(font.readBytes(), contents.getValue("entries/appearance/$hash.font").readBytes())
                assertArrayEquals(background.readBytes(), contents.getValue("entries/appearance/${PortableAppearance.BACKGROUND}").readBytes())
                assertThrows(IllegalArgumentException::class.java) { PortableAppearance.decode(bytes, emptySet()) }
            }
        }
        assertTrue(cache.list().orEmpty().isEmpty())
    }

    @Test fun invalidSettingsBatchReferencesAndLocksAreRejected() {
        for ((key, value) in listOf("tone:a" to -101, "tone:a" to 101, "opacity:a" to -1, "blur:" to 0,
            "photoMotion:夏日" to 2, "celestialMotion:Moon" to 2, "celestialMotion:Seine" to 1, "background:a" to 1,
            "brightness:a" to -1, "brightness:a" to 151, "opacity:a" to 101)) {
            assertThrows(IllegalArgumentException::class.java) { state.copy(styles = mapOf(key to value)).checked() }
        }
        val orphan = """{"batches":[{"id":"00000000-0000-0000-0000-000000000000","name":"A","createdAt":0,"keys":[{"word":"海","code":"hai"}]}]}"""
        assertThrows(IllegalArgumentException::class.java) { PortableDictionary.validate(orphan) }
        assertThrows(IllegalArgumentException::class.java) {
            PortableDictionary.validate("""{"entries":[{"word":"海","code":"hai","position":100}]}""")
        }
        assertTrue(AndroidLearningDataRestore.validLocks("64426\tnh\n96348\twd"))
        assertFalse(AndroidLearningDataRestore.validLocks("64\tn\th"))
        assertFalse(AndroidLearningDataRestore.validLocks("64\tn\u0000"))
    }
}
