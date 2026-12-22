/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RankingAssetsTest {
    @Test fun apkSliceRemainsReadableAfterClosingDescriptor() {
        val source = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/ranking/word-bigram.bin") }.first(File::isFile)
        val apk = Files.createTempFile("ranking", ".apk").toFile()
        try {
            apk.outputStream().use { out ->
                out.write(ByteArray(127))
                source.inputStream().use { it.copyTo(out) }
                out.write(ByteArray(73))
            }
            val region = apk.inputStream().use {
                assertTrue(runCatching { RankingAssets.mapRange(it.channel, 127L, apk.length()) }.isFailure)
                RankingAssets.mapRange(it.channel, 127L, source.length())
            }
            assertTrue(region.isReadOnly && region.isDirect)
            assertEquals(source.length(), region.remaining().toLong())
            WordBigram.load(region).use { model ->
                assertTrue(model.isLoaded)
                assertTrue(model.successors("的").isNotEmpty())
                model.openIndependent().use { copy ->
                    assertEquals(model.successors("的"), copy.successors("的"))
                }
            }
            assertEquals(0, region.position())
            region.limit(region.limit() - 1)
            assertFalse(WordBigram.load(region).isLoaded)
        } finally {
            apk.delete()
        }
    }

    @Test fun retireOnlyKnownCopiesAndLeaveImportedFontsAndLearningIntact() {
        val root = Files.createTempDirectory("ranking-files").toFile()
        try {
            val keep = listOf("appearance-font", "appearance-fonts/active", "user-ranking/usage.tsv", "lm/custom")
            val old = listOf("lm/word-trigram.bin", "lm/word-bigram.bin", "lm/word-lm-vocab.txt",
                "lm/.asset-version", "lm/word-lm-all-int8.onnx")
            val assets = generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "app/src/main/assets/ranking") }.first(File::isDirectory)
            for (path in keep + old) File(root, path).apply {
                requireNotNull(parentFile).mkdirs()
                when {
                    path in keep -> writeText("preserved")
                    name == ".asset-version" -> writeText("2")
                    else -> File(assets, name).copyTo(this)
                }
            }
            RankingAssets.retireBigram(root)
            assertTrue(File(root, "lm/word-lm-all-int8.onnx").isFile)
            RankingAssets.retireNeural(root)
            RankingAssets.retireBigram(root)
            RankingAssets.retireNeural(root)
            keep.forEach { assertEquals("preserved", File(root, it).readText()) }
            old.forEach { assertFalse(File(root, it).exists()) }
            val modified = File(root, "lm/word-bigram.bin")
            modified.writeBytes(File(assets, modified.name).readBytes().also { it[0] = 0 })
            RankingAssets.retireBigram(root)
            assertTrue(modified.isFile)
        } finally {
            root.deleteRecursively()
        }
    }
}
