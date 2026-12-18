// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class LearningDataTransferTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class Roots(val external: File, val files: File)

    private fun roots(name: String): Roots {
        val base = temp.newFolder(name)
        val external = File(base, "external").apply { mkdirs() }
        val files = File(base, "files").apply { mkdirs() }
        return Roots(external, files)
    }

    private fun put(root: File, path: String, text: String): File {
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.writeText(text)
        return file
    }

    private fun allContents(): Map<String, String> = mapOf(
        "data/pinyin/user.dict" to "北京\t10\n上海\t5\n",
        "data/pinyin/user.history" to "你好\t8\n再见\t3\n",
        "data/pinyin/customphrase" to "abbrev,1=词条\n",
        "data/english/hidden-words.txt" to "foo\nbar\n",
        "correction-rejections.tsv" to "1234567890\tabcdef\n"
    )

    private fun populate(root: Roots) {
        for ((path, text) in allContents()) {
            if (path.startsWith("data/")) put(root.external, path, text)
            else put(root.files, path, text)
        }
    }

    private fun archiveFile(export: File): File = export

    private fun rewrite(export: File, change: (JsonObject) -> JsonObject) {
        val root = Json.parseToJsonElement(export.readText()).jsonObject
        export.writeText(change(root).toString())
    }

    @Test
    fun roundTripsAllKnownFiles() {
        val source = roots("source")
        populate(source)
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("cache"))
        assertTrue(export.isFile)

        val target = roots("target")
        put(target.external, "data/pinyin/user.dict", "旧词条\n")
        val report = LearningDataImport(target.external, target.files).importFrom(archiveFile(export))

        assertEquals(5, report.imported.size)
        for ((path, text) in allContents()) {
            val file = if (path.startsWith("data/")) File(target.external, path) else File(target.files, path)
            assertEquals("内容应往返一致：$path", text, file.readText())
        }
        val backup = File(target.external, "data/pinyin/user.dict.bak")
        assertEquals("旧词条\n", backup.readText())
    }

    @Test
    fun rejectsUnsupportedSchemaVersion() {
        val source = roots("version-source")
        populate(source)
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("version-cache"))
        rewrite(export) { root ->
            JsonObject(root + ("schemaVersion" to JsonPrimitive(2)))
        }

        assertThrows(LearningDataFormatException::class.java) {
            LearningDataImport(roots("version-target").external, temp.newFolder("version-files")).importFrom(export)
        }
    }

    @Test
    fun rejectsSha256MismatchBeforeWriting() {
        val source = roots("sha-source")
        populate(source)
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("sha-cache"))
        rewrite(export) { root ->
            val files = root["files"]!!.jsonArray
            val first = files[0].jsonObject
            val broken = JsonObject(first + ("sha256" to JsonPrimitive("0".repeat(64))))
            JsonObject(root + ("files" to JsonArray(listOf(broken) + files.drop(1))))
        }
        val target = roots("sha-target")
        put(target.external, "data/pinyin/user.dict", "不能被覆盖\n")

        assertThrows(LearningDataIntegrityException::class.java) {
            LearningDataImport(target.external, target.files).importFrom(export)
        }
        assertEquals("不能被覆盖\n", File(target.external, "data/pinyin/user.dict").readText())
    }

    @Test
    fun missingSourceFilesAreOmittedAndDoNotDeleteTargets() {
        val source = roots("missing-source")
        put(source.external, "data/pinyin/user.dict", "新词条\n")
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("missing-cache"))

        val parsed = Json.parseToJsonElement(export.readText()).jsonObject
        assertEquals(1, parsed["files"]!!.jsonArray.size)

        val target = roots("missing-target")
        put(target.external, "data/pinyin/user.history", "保留我\n")
        val report = LearningDataImport(target.external, target.files).importFrom(export)

        assertEquals(listOf("pinyin.user.dict"), report.imported)
        assertEquals("新词条\n", File(target.external, "data/pinyin/user.dict").readText())
        assertEquals("保留我\n", File(target.external, "data/pinyin/user.history").readText())
        assertFalse(File(target.external, "data/pinyin/customphrase").exists())
    }

    @Test
    fun writeFailureRollsBackAlreadyWrittenFiles() {
        val source = roots("rollback-source")
        put(source.external, "data/pinyin/user.dict", "新字典\n")
        put(source.external, "data/pinyin/user.history", "新历史\n")
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("rollback-cache"))

        val target = roots("rollback-target")
        put(target.external, "data/pinyin/user.dict", "旧字典\n")
        put(target.external, "data/pinyin/user.history", "旧历史\n")

        var calls = 0
        val importer = LearningDataImport(target.external, target.files) { file, bytes ->
            calls++
            if (calls == 4) {
                false
            } else {
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
                true
            }
        }

        assertThrows(LearningDataWriteException::class.java) { importer.importFrom(export) }
        assertEquals("旧字典\n", File(target.external, "data/pinyin/user.dict").readText())
        assertEquals("旧历史\n", File(target.external, "data/pinyin/user.history").readText())
        assertTrue(calls >= 6)
    }

    @Test
    fun refusesToSnapshotOversizedExistingTarget() {
        val source = roots("oversize-source")
        put(source.external, "data/pinyin/user.dict", "新词条\n")
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("oversize-cache"))

        val target = roots("oversize-target")
        val existing = File(target.external, "data/pinyin/user.dict")
        existing.parentFile?.mkdirs()
        RandomAccessFile(existing, "rw").use {
            it.setLength(LearningDataExport.MAX_FILE_BYTES + 1L)
        }

        assertThrows(LearningDataFormatException::class.java) {
            LearningDataImport(target.external, target.files).importFrom(export)
        }
        assertEquals(LearningDataExport.MAX_FILE_BYTES + 1L, existing.length())
    }

    @Test
    fun rejectsUnknownKindOrPath() {
        val source = roots("path-source")
        put(source.external, "data/pinyin/user.dict", "词条\n")
        val export = LearningDataExport(source.external, source.files).exportTo(temp.newFolder("path-cache"))
        rewrite(export) { root ->
            val first = root["files"]!!.jsonArray[0].jsonObject
            val broken = JsonObject(first + ("path" to JsonPrimitive("../escape")))
            JsonObject(root + ("files" to JsonArray(listOf(broken))))
        }

        assertThrows(LearningDataFormatException::class.java) {
            LearningDataImport(roots("path-target").external, temp.newFolder("path-files")).importFrom(export)
        }
    }

    @Test
    fun digestAndBase64MatchKnownVectors() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            LearningDataDigest.sha256("abc".toByteArray())
        )
        assertEquals("aGVsbG8=", LearningBase64.encode("hello".toByteArray()))
        assertArrayEquals("hello".toByteArray(), LearningBase64.decode("aGVsbG8="))
    }

    @Test
    fun base64HandlesBinaryAndRejectsMalformedInput() {
        val bytes = ByteArray(256) { it.toByte() }
        assertArrayEquals(bytes, LearningBase64.decode(LearningBase64.encode(bytes)))
        assertEquals("", LearningBase64.encode(ByteArray(0)))
        assertArrayEquals(ByteArray(0), LearningBase64.decode(""))
        assertThrows(IllegalArgumentException::class.java) { LearningBase64.decode("A===") }
        assertThrows(IllegalArgumentException::class.java) { LearningBase64.decode("AAA") }
    }
}
