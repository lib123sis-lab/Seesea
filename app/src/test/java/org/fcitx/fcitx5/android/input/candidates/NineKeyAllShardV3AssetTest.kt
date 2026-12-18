/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Real-asset regression for the v3 (4-bit word length) shard container.
 *
 * The shipped `t9-all.idx` is a v2 index whose buckets each point at a standalone
 * `.t9a` container; decoding the first buckets and a bucket that holds a 9–10
 * character word proves the writer and the reader agree on the v3 layout.
 */
class NineKeyAllShardV3AssetTest {

    private fun asset(path: String): File {
        val candidates = listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
        return candidates.firstOrNull { it.exists() }
            ?: error("missing test asset: $path (cwd=${File(".").absolutePath})")
    }

    private fun shipped(): NineKeyAll {
        val index = NineKeyAllIndex.parse(asset(PINYIN + "t9-all.idx").readLines().asSequence())
        assertNotNull("t9-all.idx must parse", index)
        val bytes = asset(PINYIN + "t9-all.t9a").readBytes()
        val source = object : NineKeyAllBinaryShardSource {
            override fun bytes(offset: Long, length: Int): ByteArray {
                val start = offset.toInt()
                return bytes.copyOfRange(start, start + length)
            }
        }
        return NineKeyAll.forBinaryShards(index!!, source, capacity = 4)
    }

    @Test
    fun decodesTheFirstThreeShippedBuckets() {
        val all = shipped()
        val buckets = NineKeyAllIndex.parse(
            asset(PINYIN + "t9-all.idx").readLines().asSequence()
        )!!.allBuckets()
        assertTrue("expected a sharded index", buckets.size >= 3)
        for (bucket in buckets.take(3)) {
            val words = mutableListOf<String>()
            val prefix = bucket.prefix.ifEmpty { "22" }
            all.appendPrefix(prefix, words, 8)
            assertTrue("bucket $prefix should decode words", words.isNotEmpty())
        }
    }

    @Test
    fun tenCharacterWordsReachTheShardPath() {
        val all = shipped()
        val words = mutableListOf<String>()
        // "巴布亚新几内亚独立国" (10 chars, key 22289294654634923854486 in corpus-10).
        all.appendPrefix("2228929465463492385448", words, 8)
        assertTrue(
            "the 10-char word should be visible through the shard path, got=$words",
            words.any { it.length == 10 }
        )
    }

    private companion object {
        const val PINYIN = "usr/share/fcitx5/pinyin/"
    }
}
