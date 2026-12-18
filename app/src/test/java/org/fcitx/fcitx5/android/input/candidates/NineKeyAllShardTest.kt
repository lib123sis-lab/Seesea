/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清单 8：t9-all 的分片索引解析 + LRU 范围读取。 */
class NineKeyAllShardTest {

    private val lines = listOf(
        "22=阿",
        "224=阿爸|阿坝",
        "23=爱",
        "24=不",
    )

    private val content: ByteArray = (lines.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8)

    private fun buildIndex(): NineKeyAllIndex {
        val records = buildList {
            add(NineKeyAllIndex.HEADER)
            add("file=t9-all.txt")
            add("bytes=${content.size}")
            add("sha256=${"0".repeat(64)}")
            var offset = 0
            var index = 0
            while (index < lines.size) {
                val prefix = lines[index].substring(0, 2)
                var length = 0
                var count = 0
                while (index < lines.size && lines[index].startsWith(prefix)) {
                    length += lines[index].toByteArray(Charsets.UTF_8).size + 1
                    count++
                    index++
                }
                add("bucket=$prefix offset=$offset length=$length lines=$count")
                offset += length
            }
        }
        return NineKeyAllIndex.parse(records.asSequence())!!
    }

    private fun source(): NineKeyAllShardSource = object : NineKeyAllShardSource {
        override fun lines(offset: Long, length: Int): List<String> {
            val text = String(content, offset.toInt(), length, Charsets.UTF_8)
            return text.lineSequence().filter { it.isNotBlank() }.toList()
        }
    }

    @Test
    fun indexParsesBucketsAndRejectsUnrelatedInput() {
        val index = buildIndex()
        assertEquals(2, index.bucketOf("22")?.lines)
        assertEquals(4, index.totalKeys)
        assertNull(NineKeyAllIndex.parse(listOf("no header").asSequence()))
    }

    @Test
    fun prefixQueryReadsOnlyItsBucketAndIncludesTheExactKey() {
        val table = NineKeyAll.forShards(buildIndex(), source())
        val into = ArrayList<String>()
        // "22=阿" is the exact key, "224=阿爸|阿坝" the completion; both belong to the result.
        assertEquals(3, table.appendPrefix("22", into))
        assertEquals(setOf("阿", "阿爸", "阿坝"), into.toSet())
        assertTrue(table.hasKey("22"))

        // Exact-only bucket: the word of the exact key is the only hit.
        val exact = ArrayList<String>()
        assertEquals(1, table.appendPrefix("23", exact))
        assertEquals(listOf("爱"), exact)
    }

    @Test
    fun lruKeepsOnlyTheConfiguredNumberOfBuckets() {
        val table = NineKeyAll.forShards(buildIndex(), source(), capacity = 2)
        table.hasKey("22")
        table.hasKey("23")
        assertEquals(listOf("22", "23"), table.residentBuckets())

        table.hasKey("24")
        assertEquals(listOf("23", "24"), table.residentBuckets())
        assertFalse("22" in table.residentBuckets())
    }

    @Test
    fun unknownBucketIsEmptyInsteadOfCrashing() {
        val table = NineKeyAll.forShards(buildIndex(), source())
        assertEquals(0, table.appendPrefix("99", ArrayList()))
        assertFalse(table.hasKey("99"))
        assertTrue(table.residentBuckets().isEmpty())
    }
}
