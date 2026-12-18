package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Long phrases (4+ syllables) live only in the sharded all-words table; the strip only reaches
 * them through [NineKeyAll.appendPrefix]. Regression for `juzhanggujun`/`yuzhangguju`:
 * `989426448586=豫章故郡` must be reachable from the `98` shard.
 */
class NineKeyLongPhraseRealAssetTest {
    private fun pinyinDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = File(dir, "app/src/main/assets/usr/share/fcitx5/pinyin")
            if (File(candidate, "t9-all.idx").isFile) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("pinyin assets not found from ${System.getProperty("user.dir")}")
    }

    @Test
    fun longPhraseIsReachableThroughPrefixScan() {
        val dir = pinyinDir()
        val index = NineKeyAllIndex.parse(File(dir, "t9-all.idx").readLines().asSequence())
        requireNotNull(index) { "index parse returned null" }
        val bucket = index.bucketOf("98")
        requireNotNull(bucket) { "no 98 shard" }
        val container = File(dir, "t9-all.t9a").readBytes()
        val bytes = container.copyOfRange(bucket.offset.toInt(), (bucket.offset + bucket.length).toInt())
        val table = NineKeyAllBinary.decode(bytes)
        requireNotNull(table) { "decode returned null for 98" }

        val exact = ArrayList<String>(8)
        table.appendPrefix("989426448586", exact, 8)
        assertTrue("exact key words=$exact", exact.contains("豫章故郡"))

        val typedPrefix = ArrayList<String>(8)
        table.appendPrefix("98942644858", typedPrefix, 8)
        assertTrue("prefix key words=$typedPrefix", typedPrefix.contains("豫章故郡"))
    }
}
