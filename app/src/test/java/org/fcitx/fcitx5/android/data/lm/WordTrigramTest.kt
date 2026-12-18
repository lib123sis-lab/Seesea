/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Loader/parse checks for the packaged WTM1 table.
 *
 * One case runs the shipping asset (ids and scores come from the 256 MB wiki window, see
 * `word-trigram.meta.json`); the rest prove that a missing or damaged asset degrades to "no
 * signal" instead of throwing on the candidate path.
 */
class WordTrigramTest {

    private fun assetFile(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return File(candidate, "ranking/word-trigram.bin")
            dir = dir.parentFile
        }
        throw IllegalStateException("app/src/main/assets not found")
    }

    @Test
    fun shippingTableLoads() {
        val file = assetFile()
        assertTrue("missing shipping asset: $file", file.isFile)
        val table = WordTrigram.load(file)
        try {
            assertTrue(table.isLoaded)
            assertTrue(table.vocabSize > 20_000)
            assertTrue(table.contextCount > 50_000)
            assertTrue(table.entryCount > 100_000)
            assertTrue(table.tokens > 5_000_000)

            // Curated from `word-trigram.meta.json`: 一 年 -> 月, 85/201 occurrences, -0.374.
            assertTrue(table.hasContext("一", "年"))
            assertEquals(-0.374f, table.trigram("一", "年", "月"), 0.01f)
            assertEquals(0f, table.observedScore("一个普通", "工人", "家庭")!!, 0f)
            assertEquals(null, table.observedScore("一", "年", "不存在的词"))
            // A genuine quantised zero is log10(1), not an absent record.
            assertFalse(table.hasContext("另外一个", "工人"))
            val zeroScore = SentenceDecoder(trigram = table).decode(
                listOf(listOf("另外一个", "一个普通"), listOf("工人"), listOf("家庭"))
            )
            assertEquals("一个普通工人家庭", zeroScore.first().text)
            assertTrue(table.successors("一", "年", 3).isNotEmpty())
            val top = table.successors("一", "年", 5)
            for (index in 1 until top.size) {
                assertTrue("successors must be score-sorted", top[index - 1].second >= top[index].second)
            }

            // 不知 is not a bigram edge of the table, so it has no trigrams at all.
            assertFalse(table.hasContext("不", "知"))
            assertEquals(0f, table.trigram("不", "知", "道"), 0f)
            assertEquals(0f, table.trigram("一", "年", "不存在的词"), 0f)
            assertTrue(table.successors("不", "知", 3).isEmpty())
        } finally {
            table.clear()
        }
        assertFalse(table.isLoaded)
    }

    @Test
    fun missingFileIsInert() {
        val missing = File.createTempFile("word-trigram-missing", ".bin").apply { delete() }
        val table = WordTrigram.load(missing)
        try {
            assertFalse(table.isLoaded)
            assertEquals(0f, table.trigram("一", "年", "月"), 0f)
            assertFalse(table.hasContext("一", "年"))
            assertTrue(table.successors("一", "年", 3).isEmpty())
        } finally {
            table.clear()
        }
    }

    @Test
    fun truncatedFileIsInert() {
        val source = assetFile()
        if (!source.isFile) return
        val truncated = Files.createTempFile("word-trigram-truncated", ".bin").toFile()
        try {
            val bytes = source.readBytes()
            truncated.writeBytes(bytes.copyOf(1_000))
            val table = WordTrigram.load(truncated)
            try {
                assertFalse(table.isLoaded)
                assertEquals(0f, table.trigram("一", "年", "月"), 0f)
            } finally {
                table.clear()
            }
        } finally {
            truncated.delete()
        }
    }

    @Test
    fun corruptMagicIsInert() {
        val corrupt = Files.createTempFile("word-trigram-corrupt", ".bin").toFile()
        try {
            corrupt.writeBytes(ByteArray(512) { 0x41 })
            val table = WordTrigram.load(corrupt)
            try {
                assertFalse(table.isLoaded)
            } finally {
                table.clear()
            }
        } finally {
            corrupt.delete()
        }
    }
}
