/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.BigramModel

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 二.1 support: budget numbers for [BigramModel] before `ContextScorer` picks a lookup budget.
 *
 * Measures the real shipped `langmodel/zh-bigram.bin` on the host JVM:
 *  - 10,000 id + unigram + bigram lookups (the shape a context scorer will use),
 *  - mapped bytes (the model is mmapped, so it does not inflate the Java heap),
 *  - heap delta after opening (expected ~0 for the mmap itself).
 *
 * The assertions are deliberately loose: they only catch accidental O(n) scans or a runaway
 * regression, not a 2x device-vs-host difference.
 */
class BigramModelBenchmarkTest {

    private fun asset(name: String): File =
        listOf(File("src/main/assets/langmodel/$name"), File("app/src/main/assets/langmodel/$name"))
            .firstOrNull { it.isFile }
            ?: throw AssertionError("missing asset langmodel/$name under ${File(".").absolutePath}")

    @Test
    fun tenThousandContextLookupsStayInBudget() {
        val bigramFile = asset("zh-bigram.bin")
        val vocabFile = asset("vocab.bin")
        val model = BigramModel.open(bigramFile, vocabFile)
        assertNotNull("zh-bigram.bin must open", model)
        model!!

        val words = listOf(
            "中国", "人民", "今天", "天气", "我们", "你们", "他们", "什么", "怎么", "可以",
            "没有", "已经", "现在", "时候", "一个", "这个", "那个", "因为", "所以", "但是",
            "如果", "手机", "电脑", "输入", "键盘", "语音", "识别", "模型", "语言", "北京",
            "上海", "广州", "深圳", "学习", "工作", "生活", "朋友", "喜欢", "谢谢", "再见"
        )
        val ids = words.mapNotNull { word -> model.id(word).takeIf { it >= 0 }?.let { word to it } }
        assertTrue("the shipped vocabulary should know common words, got ${ids.size}", ids.size >= 10)

        // Warm-up: class loading + first page faults of the mapping.
        repeat(500) { i ->
            val (_, id) = ids[i % ids.size]
            model.unigram(id)
            model.normalizedBigram(id, ids[(i + 1) % ids.size].second)
        }

        Runtime.getRuntime().gc()
        val heapBefore = usedHeapBytes()
        System.gc()
        val heapAfterOpen = usedHeapBytes()

        val iterations = 10_000
        val started = System.nanoTime()
        var checksum = 0.0
        repeat(iterations) { i ->
            val (_, id) = ids[i % ids.size]
            checksum += model.unigram(id)
            checksum += model.normalizedBigram(id, ids[(i + 1) % ids.size].second)
        }
        val totalMs = (System.nanoTime() - started) / 1_000_000.0
        val perLookupUs = totalMs * 1000.0 / (iterations * 2)

        val mappedBytes = bigramFile.length() + vocabFile.length()
        val vocabBytes = model.vocabSize.toLong() * 8
        println(
            ("BigramBench: vocab=%d bigrams=%d mapped=%.2fMiB (vocabHashes=%.2fMiB) " +
                "heapOpenDelta=%.2fMiB heapNow=%.2fMiB 10kPairs=%.2fms perLookup=%.3fus checksum=%.1f").format(
                    model.vocabSize,
                    model.bigramCount,
                    mappedBytes / 1024.0 / 1024.0,
                    vocabBytes / 1024.0 / 1024.0,
                    (heapAfterOpen - heapBefore) / 1024.0 / 1024.0,
                    heapAfterOpen / 1024.0 / 1024.0,
                    totalMs,
                    perLookupUs,
                    checksum
                )
        )

        // ~1-3 ms on a laptop; phones are 3-6x slower. 10,000*2 lookups must stay far below
        // any UI budget even after that multiplier.
        assertTrue("10k context lookups took ${totalMs}ms", totalMs < 2_000.0)
        model.close()
    }

    private fun usedHeapBytes(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }
}
