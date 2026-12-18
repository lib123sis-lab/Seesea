// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon.pack

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LexiconPackTest {

    private val tempRoot: File = Files.createTempDirectory("lexicon-pack-test").toFile()

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun parsesManifestAndRejectsUnsupportedSchemasOrTimestamps() {
        val manifest = LexiconPackManifest.parse(
            """{"schema":"penguin-lexicon/1","version":3,"createdAt":"2026-11-25T00:00:00Z",""" +
                """"wordCount":12,"minAppVersion":430,"notes":"v1"}"""
        )
        assertEquals(3, manifest.version)
        assertEquals(12, manifest.wordCount)
        assertEquals(430, manifest.minAppVersion)

        val missingNotes = LexiconPackManifest.parse(
            """{"schema":"penguin-lexicon/1","version":1,"createdAt":"2026-11-25T00:00:00Z",""" +
                """"wordCount":0,"minAppVersion":0}"""
        )
        assertEquals("", missingNotes.notes)

        assertThrows(IllegalArgumentException::class.java) {
            LexiconPackManifest.parse(
                """{"schema":"penguin-lexicon/2","version":1,"createdAt":"2026-11-25T00:00:00Z",""" +
                    """"wordCount":1,"minAppVersion":0,"notes":""}"""
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LexiconPackManifest.parse(
                """{"schema":"penguin-lexicon/1","version":1,"createdAt":"yesterday",""" +
                    """"wordCount":1,"minAppVersion":0,"notes":""}"""
            )
        }
    }

    @Test
    fun repositoryPicksHighestSupportedVersionPerPack() {
        writePack("alpha", 1, 0, "淘宝\ttao'bao\t100\n")
        writePack("alpha", 3, 0, "淘宝\ttao'bao\t300\n河蟹\the'xie\t30\n")
        writePack("beta", 2, 999, "拼音\tpin'yin\t10\n")

        val repository = LexiconPackRepository(tempRoot, appVersionCode = 100)
        assertEquals(
            listOf("alpha" to 1, "alpha" to 3, "beta" to 2),
            repository.installedPacks().map { it.id to it.manifest.version })
        val active = repository.activePacks()
        assertEquals(listOf("alpha"), active.map { it.id })
        assertEquals(3, active.single().manifest.version)
        assertEquals(listOf("淘宝", "河蟹"), repository.entries().map { it.word }.toList())
    }

    @Test
    fun entriesSkipMalformedRowsAndMergeExternalWordsFirst() {
        writePack(
            "user", 1, 0,
            "# comment\n" +
                "淘宝\ttao'bao\t9800\n" +
                "bad row\n" +
                "河蟹\the'xie\t1200\n" +
                "坏码\tbad-pinyin\t10\n" +
                "零频\tling'pin\t0\n"
        )
        val repository = LexiconPackRepository(tempRoot, appVersionCode = 1)
        val entries = repository.entries().toList()
        assertEquals(listOf("淘宝", "河蟹"), entries.map { it.word })
        assertEquals(9800, entries.first().frequency)

        val builtin = sequenceOf(
            LexiconEntry("淘宝", "tao'bao", 1),
            LexiconEntry("拼音", "pin'yin", 7)
        )
        val merged = repository.mergedEntries(builtin).toList()
        assertEquals(listOf("淘宝", "河蟹", "拼音"), merged.map { it.word })
        assertEquals(9800, merged.first().frequency)
    }

    @Test
    fun importerVerifiesShaAndRollsBackOnBadArchives() {
        val goodWords = "淘宝\ttao'bao\t9800\n河蟹\the'xie\t1200\n"
        val goodZip = packZip(version = 1, wordCount = 2, words = goodWords)
        val goodSha = sha256(goodZip)
        val importer = LexiconPackImporter(tempRoot, appVersionCode = 100)

        val installed = importer.importStream(ByteArrayInputStream(goodZip), "user", goodSha)
        assertEquals(2, installed.manifest.wordCount)
        assertTrue(File(tempRoot, "user/1/words.tsv").isFile)
        assertEquals(listOf("淘宝", "河蟹"), LexiconPackRepository(tempRoot, 100).entries().map { it.word }.toList())

        assertThrows(IllegalArgumentException::class.java) {
            importer.importStream(ByteArrayInputStream(goodZip), "user", "0".repeat(64))
        }
        assertEquals("no staging/import leftovers", setOf("user"), tempRoot.listFiles()!!.map { it.name }.toSet())

        val brokenZip = packZip(version = 2, wordCount = 5, words = goodWords)
        assertThrows(IllegalArgumentException::class.java) {
            importer.importStream(ByteArrayInputStream(brokenZip), "user", sha256(brokenZip))
        }
        assertFalse(File(tempRoot, "user/2").exists())
        assertEquals(listOf("淘宝", "河蟹"), LexiconPackRepository(tempRoot, 100).entries().map { it.word }.toList())
    }

    private fun writePack(id: String, version: Int, minAppVersion: Int, words: String) {
        val dir = File(tempRoot, "$id/$version")
        assertTrue(dir.mkdirs())
        File(dir, LexiconPack.MANIFEST_FILE).writeText(
            """{"schema":"penguin-lexicon/1","version":$version,"createdAt":"2026-11-25T00:00:00Z",""" +
                """"wordCount":${words.lines().count { it.isNotBlank() && !it.startsWith("#") }},""" +
                """"minAppVersion":$minAppVersion,"notes":"test"}""",
            Charsets.UTF_8
        )
        File(dir, LexiconPack.WORDS_FILE).writeText(words, Charsets.UTF_8)
    }

    private fun packZip(version: Int, wordCount: Int, words: String): ByteArray {
        val manifest =
            """{"schema":"penguin-lexicon/1","version":$version,"createdAt":"2026-11-25T00:00:00Z",""" +
                """"wordCount":$wordCount,"minAppVersion":0,"notes":"test"}"""
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            zip.putNextEntry(ZipEntry(LexiconPack.MANIFEST_FILE))
            zip.write(manifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(LexiconPack.WORDS_FILE))
            zip.write(words.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return buffer.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
