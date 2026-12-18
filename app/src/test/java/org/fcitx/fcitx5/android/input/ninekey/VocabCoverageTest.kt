/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 词表覆盖率地板：t9-full 里有多少词能在 langmodel/vocab.bin 里查到 id。
 *
 * 为什么重要：id < 0 的词拿不到 unigram/bigram 分，上下文重排对它们完全不起作用。
 * 2026-12-03 实测 146,645 词里 124,170 可查（84.67%），缺口集中在人名/地名/生僻专名
 * （八佰伴、耙齿沥水库、阿宝…），这解释了为什么「前文特征」在部分查询上 observations 为空。
 * 换词表或换语言模型时必须守住这条线，否则候选排序会静默退化。
 */
class VocabCoverageTest {

    private class Vocab(file: File) {
        private val buffer: ByteBuffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        private val size: Int = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).getInt(8)

        private fun hash64(bytes: ByteArray): Long {
            var value = -0x340D631B7BDDDCDBL
            for (byte in bytes) {
                value = value xor (byte.toLong() and 0xFF)
                value *= 0x100000001B3L
            }
            return value
        }

        fun id(word: String): Int {
            val target = hash64(word.toByteArray(Charsets.UTF_8))
            var low = 0
            var high = size - 1
            while (low <= high) {
                val middle = (low + high) ushr 1
                val candidate = buffer.getLong(12 + middle * 8)
                when {
                    candidate < target -> low = middle + 1
                    candidate > target -> high = middle - 1
                    else -> return middle
                }
            }
            return -1
        }
    }

    private fun assetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
            File(System.getProperty("user.dir"), "app/src/main/assets"),
            File(System.getProperty("user.dir"), "src/main/assets"),
        )
        return candidates.first { it.isDirectory }
    }

    @Test
    fun shippedWordListMostlyResolvesIntoTheLanguageModel() {
        val assets = assetsDir()
        val vocab = Vocab(File(assets, "langmodel/vocab.bin"))
        var total = 0
        var covered = 0
        val missing = ArrayList<String>()
        File(assets, "usr/share/fcitx5/pinyin/t9-full.txt").forEachLine { line ->
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEachLine
            val word = line.substring(eq + 1).substringBefore('|')
            if (word.isEmpty()) return@forEachLine
            total++
            if (vocab.id(word) >= 0) covered++ else if (missing.size < 15) missing += word
        }
        val ratio = covered.toDouble() / total
        println("VOCAB total=$total covered=$covered ratio=${"%.4f".format(ratio)}")
        println("VOCAB missing sample=$missing")
        assertTrue("词表规模异常小（$total），资产可能被换过", total >= 140_000)
        assertTrue("覆盖率 ${"%.2f".format(ratio)} 低于 0.80：语言模型覆盖的常用词太少", ratio >= 0.80)
    }
}
