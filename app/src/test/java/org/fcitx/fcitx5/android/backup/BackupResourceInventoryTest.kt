// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.BackupResourceInventory
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class BackupResourceInventoryTest {
    @get:Rule val temp = TemporaryFolder()
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private val descriptor = """{"files":{"voice/model-en.zip":"${"a".repeat(64)}","README.md":"${"b".repeat(64)}"}}""".toByteArray()
    private fun definition() = BackupResourceInventory.Definition(BackupResourceInventory.Kind.DOWNLOAD, "sample", "v1", 4, hash("test".toByteArray()))
    private fun file(root: File, suffix: String, text: String): File = File(root, "data/pinyin/dictionaries/optional-download-sample$suffix").apply { parentFile!!.mkdirs(); writeText(text) }
    @Test fun recordsVerifiedDisabledPackWithoutCopyingItsContent() {
        val root = temp.newFolder(); file(root, ".dict.disable", "test")
        val output = BackupResourceInventory.encode(root, descriptor, listOf(definition()))
        val json = Json.parseToJsonElement(output.toString(Charsets.UTF_8)).jsonObject
        assertEquals(setOf("voice/model-en.zip"), json.getValue("packagedAssets").jsonObject.keys)
        val pack = json.getValue("optionalDictionaries").jsonArray.single().jsonObject
        assertFalse(pack.getValue("conflict").jsonPrimitive.boolean)
        val state = pack.getValue("files").jsonArray.single().jsonObject
        assertTrue(state.getValue("matchesCurrentVersion").jsonPrimitive.boolean)
        assertFalse(state.getValue("enabledByFilename").jsonPrimitive.boolean)
        assertEquals(hash("test".toByteArray()), state.getValue("sha256").jsonPrimitive.content)
        assertFalse(output.toString(Charsets.UTF_8).contains("\"payload\""))
    }
    @Test fun missingOutdatedAndConflictingPacksAreNotReportedAsCurrent() {
        val root = temp.newFolder()
        fun pack() = Json.parseToJsonElement(BackupResourceInventory.encode(root, descriptor, listOf(definition())).toString(Charsets.UTF_8))
            .jsonObject.getValue("optionalDictionaries").jsonArray.single().jsonObject
        assertTrue(pack().getValue("files").jsonArray.isEmpty())
        file(root, ".dict", "bad!")
        assertFalse(pack().getValue("files").jsonArray.single().jsonObject.getValue("matchesCurrentVersion").jsonPrimitive.boolean)
        file(root, ".dict.disable", "test")
        assertTrue(pack().getValue("conflict").jsonPrimitive.boolean)
        assertEquals("bad!", File(root, "data/pinyin/dictionaries/optional-download-sample.dict").readText())
    }
    @Test fun personalFilesAreNotEnumeratedOrIncluded() {
        val root = temp.newFolder()
        File(root, "data/pinyin").mkdirs()
        File(root, "data/pinyin/customphrase").writeText("PRIVATE_SYNTHETIC_PHRASE")
        File(root, "data/pinyin/dictionaries").mkdirs()
        File(root, "data/pinyin/dictionaries/user.dict").writeText("PRIVATE_SYNTHETIC_WORD")
        val output = BackupResourceInventory.encode(root, descriptor, listOf(definition())).toString(Charsets.UTF_8)
        assertFalse(output.contains("PRIVATE_SYNTHETIC")); assertFalse(output.contains("user.dict"))
    }
    @Test fun untrustedIdentifiersAndDuplicateDefinitionsAreRejected() {
        val root = temp.newFolder()
        fun rejects(block: () -> Unit) { try { block(); fail("expected rejection") } catch (_: IllegalArgumentException) {} }
        rejects { BackupResourceInventory.encode(root, descriptor, listOf(definition(), definition())) }
        rejects { BackupResourceInventory.encode(root, descriptor, listOf(definition().copy(id = "../user"))) }
        rejects { BackupResourceInventory.encode(root, descriptor, listOf(definition().copy(bytes = Long.MAX_VALUE))) }
    }
}
