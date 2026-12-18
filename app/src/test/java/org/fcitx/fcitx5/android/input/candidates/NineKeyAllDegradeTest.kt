/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 C：`t9-all.t9a` 的某个桶损坏时，九键词表不能静默变空。
 *
 * 真实路径是 `NineKeyAll.load` 的 `degrade` lambda（`fromFull(t9-full)`），这里用
 * [NineKeyAll.forBinaryShards] 注入同样的 fallback，验证「坏桶 → degraded → 回退表仍能查到
 * 微信 / 终于」，且**没坏**的桶不会误触发回退。
 */
class NineKeyAllDegradeTest {

    private val fullTable = NineKeyFull.parse(
        sequenceOf(
            "#t9-full v1",
            "934946=微信|wei'xin",
            "9466498=终于|zhong'yu",
        )
    )

    private fun binaryIndex(buckets: List<Pair<String, Pair<Long, Int>>>): NineKeyAllIndex {
        val lines = sequenceOf(
            "#t9-all-idx v2",
            "file=t9-all.t9a",
            "bytes=64",
            "sha256=00",
        ) + buckets.asSequence().map { (prefix, range) ->
            "bucket=$prefix offset=${range.first} length=${range.second} lines=1"
        }
        return NineKeyAllIndex.parse(lines)!!
    }

    private class BytesSource(private val bytes: ByteArray) : NineKeyAllBinaryShardSource {
        override fun bytes(offset: Long, length: Int): ByteArray =
            bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
    }

    private class LineSource(private val lines: List<String>) : NineKeyAllShardSource {
        override fun lines(offset: Long, length: Int): List<String> = lines
    }

    private fun corruptSource() = BytesSource(ByteArray(32) { 0x7F })

    @Test
    fun corruptBucketDegradesAndStillFindsBothWords() {
        val index = binaryIndex(
            listOf(
                "93" to (0L to 32),
                "94" to (32L to 32),
            )
        )
        val table = NineKeyAll.forBinaryShards(index, corruptSource(), capacity = 1) {
            NineKeyAll.fromFull(fullTable)
        }
        // 坏桶被解码时 degraded 置位，之后 hasKey 走回退表；微信（934946）与终于（9466498）
        // 分别落在两个桶，都应该查得到。
        assertTrue(table.hasKey("934946"))
        assertTrue(table.hasKey("9466498"))
        assertEquals(2, table.size) // 分片模式 size 取 index.totalKeys
    }

    @Test
    fun corruptBucketDegradesForPrefixQueries() {
        val index = binaryIndex(listOf("93" to (0L to 32)))
        val table = NineKeyAll.forBinaryShards(index, corruptSource(), capacity = 1) {
            NineKeyAll.fromFull(fullTable)
        }
        val words = ArrayList<String>()
        assertEquals(1, table.appendPrefix("9349", words, max = 4))
        assertEquals(listOf("微信"), words)
        val other = ArrayList<String>()
        assertEquals(1, table.appendPrefix("9466", other, max = 4))
        assertEquals(listOf("终于"), other)
    }

    @Test
    fun fallbackIsOnlyUsedAfterABucketActuallyFails() {
        // 索引里没有 94 桶：查 9466498 只是「未命中」，不应触发降级。
        val index = binaryIndex(listOf("93" to (0L to 32)))
        var fallbackCalls = 0
        val table = NineKeyAll.forBinaryShards(index, corruptSource(), capacity = 1) {
            fallbackCalls++
            NineKeyAll.fromFull(fullTable)
        }
        assertFalse(table.hasKey("9466498"))
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun decodableTextBucketDoesNotDegrade() {
        val index = NineKeyAllIndex.parse(
            sequenceOf(
                "#t9-all-idx v1",
                "bytes=64",
                "sha256=00",
                "bucket=93 offset=0 length=12 lines=1",
            )
        )!!
        val text = NineKeyAll.forShards(index, LineSource(listOf("934946=微信")), capacity = 1)
        assertTrue(text.hasKey("934946"))
        assertEquals(listOf("93"), text.residentBuckets())
        // 正常桶不会被误判为 degraded：查不到的键只是未命中。
        assertFalse(text.hasKey("9466498"))
    }

    @Test
    fun fullOnlyTableAnswersHasKeyAndPrefix() {
        val table = NineKeyAll.fromFull(fullTable)
        assertTrue(table.hasKey("934946"))
        assertTrue(table.hasKey("9466498"))
        assertFalse(table.hasKey("99999999"))
        val words = ArrayList<String>()
        assertEquals(1, table.appendPrefix("9349", words, max = 4))
        assertEquals(listOf("微信"), words)
    }

    @Test
    fun fullOnlyTableIgnoresShardedIndex() {
        // fromFull 的 fullOnly 优先于 sharded：即便索引有桶，也不该去读它。
        val index = binaryIndex(listOf("93" to (0L to 32)))
        var sourceCalls = 0
        val source = object : NineKeyAllBinaryShardSource {
            override fun bytes(offset: Long, length: Int): ByteArray {
                sourceCalls++
                return ByteArray(length)
            }
        }
        val sharded = NineKeyAll.forBinaryShards(index, source, capacity = 1)
        assertFalse(sharded.hasKey("934946"))
        assertTrue(sourceCalls >= 1)
        val table = NineKeyAll.fromFull(fullTable)
        assertTrue(table.residentBuckets().isEmpty())
        assertTrue(table.hasKey("934946"))
    }
}
