/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F1: keeps the cost of the nine-key whole-dictionary shard honest.
 *
 * The numbers are printed (and only loosely asserted) because this runs on the host JVM, not on
 * the phone: the phone is 3-6x slower on the same single-threaded decode. The bounds exist to
 * catch an accidental O(n^2) or a regression that makes the first bucket cost seconds; they are
 * deliberately far above the measured values.
 */
class NineKeyAllBinaryPerfTest {

    private fun pinyinDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = File(dir, "app/src/main/assets/usr/share/fcitx5/pinyin")
            if (File(candidate, "t9-all.t9a").isFile) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("pinyin assets not found from ${System.getProperty("user.dir")}")
    }

    @Test
    fun bucketDecodeAndPrefixQueryStayFast() {
        val dir = pinyinDir()
        val indexStarted = System.nanoTime()
        val index = requireNotNull(
            NineKeyAllIndex.parse(File(dir, "t9-all.idx").readLines().asSequence())
        )
        val indexMs = (System.nanoTime() - indexStarted) / 1_000_000.0

        val buckets = index.allBuckets()
        assertTrue("buckets=${buckets.size}", buckets.isNotEmpty())
        val container = File(dir, "t9-all.t9a").readBytes()

        fun decode(bucket: NineKeyAllIndex.Bucket): NineKeyAll {
            val bytes = container.copyOfRange(bucket.offset.toInt(), (bucket.offset + bucket.length).toInt())
            return requireNotNull(NineKeyAllBinary.decode(bytes)) { "decode failed for ${bucket.prefix}" }
        }

        // First decode includes class loading / JIT warm-up; keep it to measure the cold path.
        val coldStarted = System.nanoTime()
        val cold = decode(buckets.first())
        val coldMs = (System.nanoTime() - coldStarted) / 1_000_000.0

        // Warm decodes of the same bucket: what a cache miss at a 2-digit prefix switch costs
        // after the keyboard has been used once.
        val warmStarted = System.nanoTime()
        repeat(3) { decode(buckets.first()) }
        val warmMs = (System.nanoTime() - warmStarted) / 1_000_000.0 / 3

        val largest = buckets.maxByOrNull { it.length } ?: buckets.first()
        val largestStarted = System.nanoTime()
        val largestTable = decode(largest)
        val largestMs = (System.nanoTime() - largestStarted) / 1_000_000.0

        val queryStarted = System.nanoTime()
        var added = 0
        repeat(20) {
            val out = ArrayList<String>(16)
            added += cold.appendPrefix(cold.bucketPrefixForTest(buckets.first()), out, 32)
        }
        val queryMs = (System.nanoTime() - queryStarted) / 1_000_000.0 / 20

        // 三.9-d: what the first keypress costs once the index shard is published:
        // one cold bucket decode + the 2-digit prefix query that fills the first screen.
        // Target from the 2026-11-25 acceptance list is <= 60 ms on a phone; this host JVM
        // number is reported as the lower bound and the assertion stays 2x loose.
        val firstQueryStarted = System.nanoTime()
        val firstScreenWords = ArrayList<String>(32)
        val firstBucketPrefix = buckets.first().prefix.ifEmpty { "22" }
        val firstScreenAdded = cold.appendPrefix(firstBucketPrefix, firstScreenWords, 32)
        val firstQueryMs = (System.nanoTime() - firstQueryStarted) / 1_000_000.0
        val firstScreenMs = coldMs + firstQueryMs

        println(
            "NineKeyAllBinaryPerf: index=%.2fms cold=%.2fms warm3avg=%.2fms largest(%s,%dB)=%.2fms queryavg=%.3fms added=%d firstScreen=%.2fms (cold %.2f + query %.2f, added %d, target<=60ms)".format(
                indexMs, coldMs, warmMs, largest.prefix, largest.length, largestMs, queryMs, added,
                firstScreenMs, coldMs, firstQueryMs, firstScreenAdded
            )
        )

        assertTrue("cold decode ${coldMs}ms", coldMs < 2000.0)
        assertTrue("largest bucket decode ${largestMs}ms", largestMs < 3000.0)
        assertTrue("first screen ${firstScreenMs}ms", firstScreenMs < 120.0)
        assertNotNull(largestTable)
    }

    /** The bucket prefix itself is a valid 2-digit key prefix inside that bucket. */
    private fun NineKeyAll.bucketPrefixForTest(bucket: NineKeyAllIndex.Bucket): String = bucket.prefix
}
