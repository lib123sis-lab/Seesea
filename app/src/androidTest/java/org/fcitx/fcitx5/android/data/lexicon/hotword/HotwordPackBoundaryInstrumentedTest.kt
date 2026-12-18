// SPDX-License-Identifier: GPL-3.0-or-later
package org.fcitx.fcitx5.android.data.lexicon.hotword

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HotwordPackBoundaryInstrumentedTest {
    @Test
    fun installsTheUnicodeBoundaryAndKeepsItWhenTheNextPackIsRejected() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val scratch = Files.createTempDirectory(cache.toPath(), "e6-hotword-boundary-").toFile()
        try {
            val root = File(scratch, "packs")
            val repo = HotwordRepository(root)
            val word = "𠀀".repeat(32)
            val pinyin = "a".repeat(60)
            val valid = pack(File(scratch, "valid.zip"), "1.0.0", "$word\t$pinyin\t1.2\t综合\n")
            assertTrue(repo.install(valid) is HotwordPackInstallResult.Installed)
            assertEquals(listOf(word), repo.lookup(pinyin).map { it.word })

            val invalid = pack(File(scratch, "invalid.zip"), "2.0.0", "$word\t$pinyin\t100.0000001\t综合\n")
            assertEquals(
                HotwordPackInstallResult.PayloadRejected(HotwordPackProblem.WORDS_UNREADABLE),
                repo.install(invalid),
            )
            assertEquals("1.0.0", repo.activePack()?.manifest?.version)
            assertEquals(listOf(word), HotwordRepository(root).lookup(pinyin).map { it.word })
        } finally {
            scratch.deleteRecursively()
        }
    }

    private fun pack(file: File, version: String, line: String): File {
        val words = line.toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(words).joinToString("") { "%02x".format(it) }
        val manifest = """
            {"format":"hotword-pack/v1","formatVersion":1,"id":"e6-hotword-test","name":"Hotword boundary fixture",
             "version":"$version","wordCount":1,"files":{"words.tsv":{"sha256":"$hash","bytes":${words.size}}},"bytes":${words.size}}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("words.tsv"))
            zip.write(words)
            zip.closeEntry()
        }
        return file
    }
}
