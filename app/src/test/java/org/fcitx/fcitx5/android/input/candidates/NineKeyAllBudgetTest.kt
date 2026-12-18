/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2 (2026-11-24): the t9-all shard cache must follow the device's memory class — 20 MiB / five
 * buckets normally, 6 MiB / two buckets on low-RAM devices — and TRIM_MEMORY must release the
 * decoded buckets without breaking queries (they reload from the asset).
 */
class NineKeyAllBudgetTest {

    private val lines = listOf(
        "22=阿",
        "224=阿爸|阿坝",
        "23=爱",
        "24=不",
        "25=才",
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
    fun lowRamUsesSmallerBudgetAndCapacity() {
        assertEquals(20L * 1024 * 1024, NineKeyAll.shardBudget(lowRamDevice = false))
        assertEquals(16L * 1024 * 1024, NineKeyAll.shardBudget(lowRamDevice = true))
        assertEquals(5, NineKeyAll.shardCapacity(lowRamDevice = false))
        assertEquals(2, NineKeyAll.shardCapacity(lowRamDevice = true))
    }

    @Test
    fun lowRamBudgetFitsTheLargestDecodedBucket() {
        // Measured 2026-11-24 from t9-all.t9a bucket 94 (118,429 keys / 145,765 words,
        // 8,601,723 B container): ~15.28 MiB of live Strings + arrays. A smaller low-RAM
        // budget would fail to hold even one bucket and make every two-digit prefix re-decode.
        val largestBucketBytes = 15_286_272L
        assertTrue(NineKeyAll.shardBudget(lowRamDevice = true) >= largestBucketBytes)
    }

    @Test
    fun byteBudgetEvictsOldestBucket() {
        // 1 byte of budget forces the LRU down to the single most-recent bucket.
        val table = NineKeyAll.forShards(buildIndex(), source(), capacity = 5, maxResidentBytes = 1L)
        table.hasKey("22")
        table.hasKey("23")
        assertEquals(listOf("23"), table.residentBuckets())
    }

    @Test
    fun trimMemoryDropsBucketsButKeepsQueriesWorking() {
        val table = NineKeyAll.forShards(buildIndex(), source())
        table.hasKey("22")
        table.hasKey("23")
        assertEquals(2, table.residentBuckets().size)

        table.trimMemory()
        assertTrue(table.residentBuckets().isEmpty())

        // The snapshot itself is still valid: the next query re-decodes its bucket.
        assertTrue(table.hasKey("22"))
        assertTrue(table.residentBuckets().contains("22"))
    }
}
