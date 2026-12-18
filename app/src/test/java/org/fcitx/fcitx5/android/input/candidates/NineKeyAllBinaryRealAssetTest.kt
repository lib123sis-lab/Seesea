package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NineKeyAllBinaryRealAssetTest {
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
    fun decodesRealBucketsFromAsset() {
        val dir = pinyinDir()
        val index = NineKeyAllIndex.parse(File(dir, "t9-all.idx").readLines().asSequence())
        requireNotNull(index) { "index parse returned null" }
        val buckets = index.allBuckets()
        assertTrue("buckets=${buckets.size}", buckets.isNotEmpty())
        val container = File(dir, "t9-all.t9a").readBytes()
        for (bucket in buckets.take(3)) {
            val bytes = container.copyOfRange(bucket.offset.toInt(), (bucket.offset + bucket.length).toInt())
            val table = NineKeyAllBinary.decode(bytes)
            requireNotNull(table) { "decode returned null for prefix ${bucket.prefix}" }
            assertTrue(table.size > 0)
        }
    }
}
