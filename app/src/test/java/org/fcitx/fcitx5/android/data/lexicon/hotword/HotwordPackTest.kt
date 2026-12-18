/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lexicon.hotword

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HotwordPackTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun root(): File = temp.newFolder("hotword")

    private fun zip(dest: File, manifest: String? = HotwordTestFixtures.manifestJson(), words: ByteArray? = HotwordTestFixtures.DEFAULT_WORDS, extra: Map<String, ByteArray> = emptyMap()): File =
        HotwordTestFixtures.zip(dest, manifest, words, extra)

    @Test
    fun installsValidPackAndLaysOutFiles() {
        val root = root()
        val result = HotwordPackInstaller.install(root, zip(temp.newFile("pack.zip")))
        val installed = result as HotwordPackInstallResult.Installed
        assertEquals(HotwordTestFixtures.DEFAULT_ID, installed.manifest.id)
        assertEquals(3, installed.manifest.wordCount)
        assertTrue(File(root, "penguin-hotword-zh/manifest.json").isFile)
        assertTrue(File(root, "penguin-hotword-zh/words.tsv").isFile)
        assertTrue(File(root, "penguin-hotword-zh.meta").isFile)
    }

    @Test
    fun installedPackIsRereadByTheRepository() {
        val root = root()
        val repository = HotwordRepository(root)
        val result = repository.install(zip(temp.newFile("pack.zip")))
        assertTrue(result is HotwordPackInstallResult.Installed)
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
        assertEquals(listOf("星巴克"), repository.lookup("xingbake").map { it.word })
        assertEquals(HotwordTestFixtures.DEFAULT_ID, repository.activePack()?.id)
    }

    @Test
    fun installsSupplementaryCharactersAtTheWordLimitWithMaximumPinyin() {
        val word = "𠀀".repeat(32)
        val pinyin = "a".repeat(60)
        val words = HotwordTestFixtures.wordsText("${word}\t${pinyin}\t1.2\t综合")
        val repo = HotwordRepository(root())
        val pack = zip(temp.newFile("supplementary.zip"), HotwordTestFixtures.manifestJson(words = words, wordCount = 1), words)

        assertTrue(repo.install(pack) is HotwordPackInstallResult.Installed)
        assertEquals(listOf(word), repo.lookup(pinyin).map { it.word })
    }

    @Test
    fun rejectsWeightsOutsideTheWireRangeBeforeRoundingToFloat() {
        val words = HotwordTestFixtures.wordsText("星巴克\txingbake\t100.0000001\t品牌")
        val pack = zip(temp.newFile("rounded-weight.zip"), HotwordTestFixtures.manifestJson(words = words, wordCount = 1), words)

        val result = HotwordPackInstaller.install(root(), pack)
        assertEquals(HotwordPackInstallResult.PayloadRejected(HotwordPackProblem.WORDS_UNREADABLE), result)
    }

    @Test
    fun rejectsUnexpectedZipEntry() {
        val result = HotwordPackInstaller.install(
            root(),
            zip(temp.newFile("pack.zip"), extra = mapOf("res/raw/evil.sh" to "rm -rf".toByteArray()))
        )
        assertEquals(HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.UNEXPECTED_ENTRY), result)
    }

    @Test
    fun rejectsZipWithoutManifest() {
        val result = HotwordPackInstaller.install(
            root(),
            zip(temp.newFile("pack.zip"), manifest = null)
        )
        assertEquals(HotwordPackInstallResult.ZipRejected(HotwordPackZipReject.MISSING_MANIFEST), result)
    }

    @Test
    fun rejectsWrongDigest() {
        val result = HotwordPackInstaller.install(
            root(),
            zip(temp.newFile("pack.zip"), manifest = HotwordTestFixtures.manifestJson(sha256 = "0".repeat(64)))
        )
        assertEquals(
            HotwordPackInstallResult.PayloadRejected(HotwordPackProblem.WORDS_SHA256_MISMATCH),
            result
        )
    }

    @Test
    fun rejectsWrongSize() {
        val words = HotwordTestFixtures.DEFAULT_WORDS
        val result = HotwordPackInstaller.install(
            root(),
            zip(
                temp.newFile("pack.zip"),
                manifest = HotwordTestFixtures.manifestJson(words = words, bytes = words.size + 10L)
            )
        )
        assertEquals(HotwordPackInstallResult.PayloadRejected(HotwordPackProblem.SIZE_MISMATCH), result)
    }

    @Test
    fun rejectsWordCountMismatch() {
        val result = HotwordPackInstaller.install(
            root(),
            zip(temp.newFile("pack.zip"), manifest = HotwordTestFixtures.manifestJson(wordCount = 7))
        )
        assertEquals(
            HotwordPackInstallResult.PayloadRejected(HotwordPackProblem.WORD_COUNT_MISMATCH),
            result
        )
    }

    @Test
    fun rejectsMalformedPayload() {
        val words = HotwordTestFixtures.wordsText("没有制表符的一行")
        val result = HotwordPackInstaller.install(
            root(),
            zip(
                temp.newFile("pack.zip"),
                manifest = HotwordTestFixtures.manifestJson(words = words, wordCount = 1),
                words = words
            )
        )
        assertEquals(HotwordPackInstallResult.PayloadRejected(HotwordPackProblem.WORDS_UNREADABLE), result)
    }

    @Test
    fun rejectsUnsupportedFormatVersion() {
        val result = HotwordPackInstaller.install(
            root(),
            zip(temp.newFile("pack.zip"), manifest = HotwordTestFixtures.manifestJson(formatVersion = 2))
        )
        assertEquals(
            HotwordPackInstallResult.ManifestRejected(HotwordPackReject.UNSUPPORTED_FORMAT_VERSION),
            result
        )
    }

    @Test
    fun failedUpgradeKeepsPreviousPack() {
        val root = root()
        val repository = HotwordRepository(root)
        assertTrue(repository.install(zip(temp.newFile("v1.zip"))) is HotwordPackInstallResult.Installed)
        val broken = zip(
            temp.newFile("v2.zip"),
            manifest = HotwordTestFixtures.manifestJson(version = "2.0.0", sha256 = "f".repeat(64))
        )
        val failed = repository.install(broken)
        assertTrue(failed is HotwordPackInstallResult.PayloadRejected)
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
        assertEquals("1.0.0", repository.activePack()?.manifest?.version)
    }

    @Test
    fun upgradeReplacesTheWordsOfTheSamePackId() {
        val root = root()
        val repository = HotwordRepository(root)
        assertTrue(repository.install(zip(temp.newFile("v1.zip"))) is HotwordPackInstallResult.Installed)
        val words = HotwordTestFixtures.wordsText("星巴克\txingbake\t0.9\t品牌")
        val upgrade = zip(
            temp.newFile("v2.zip"),
            manifest = HotwordTestFixtures.manifestJson(version = "1.1.0", words = words, wordCount = 1),
            words = words
        )
        assertTrue(repository.install(upgrade) is HotwordPackInstallResult.Installed)
        assertEquals("1.1.0", repository.activePack()?.manifest?.version)
        assertTrue(repository.lookup("hangzhou").isEmpty())
        assertEquals(listOf("星巴克"), repository.lookup("xingbake").map { it.word })
    }

    @Test
    fun uninstallRemovesPackAndFallsBackToBuiltin() {
        val root = root()
        val repository = HotwordRepository(root, builtin = { listOf(Hotword("行吧", "xingba", 0.5f, HotwordCategory.NETWORK)) })
        assertTrue(repository.install(zip(temp.newFile("pack.zip"))) is HotwordPackInstallResult.Installed)
        assertTrue(repository.uninstall("penguin-hotword-zh"))
        assertFalse(File(root, "penguin-hotword-zh").exists())
        assertTrue(repository.packs().isEmpty())
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
        assertEquals(0.5f, repository.lookup("xingba").first { it.word == "行吧" }.weight)
    }

    @Test
    fun missingManifestIsReportedAsBrokenNotReady() {
        val root = root()
        val dir = File(root, "penguin-hotword-zh")
        dir.mkdirs()
        File(dir, HotwordPackFormats.WORDS_FILE).writeBytes(HotwordTestFixtures.DEFAULT_WORDS)
        val pack = HotwordRepository(root).packs().single()
        assertEquals(HotwordPackState.Broken(HotwordPackProblem.MISSING_MANIFEST), pack.state)
        assertNotNull(pack.id)
    }
}
