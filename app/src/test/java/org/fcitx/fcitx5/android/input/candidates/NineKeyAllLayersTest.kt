/*
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * 任务三.5：外置九键包与内置词表是“叠加（并集）”关系，外置包（curated）排在前面。
 * 本测试用纯 JVM 的文本分片表（不碰 assets）验证层的合并、去重、截断与内存裁剪。
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyAllIndex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyAllLayersTest {

    @Test
    fun layersExtendPrefixResultsAfterPrimary() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        val builtin = table(buckets = mapOf("93" to listOf("934945=威信")))
        val merged = primary.withLayers(listOf(builtin))

        val out = mutableListOf<String>()
        merged.appendPrefix("9349", out, 12)

        assertEquals(listOf("微信", "威信"), out)
    }

    @Test
    fun layersDoNotDuplicateWordsFromThePrimaryTable() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        val builtin = table(buckets = mapOf("93" to listOf("934946=微信|934945=威信")))
        val merged = primary.withLayers(listOf(builtin))

        val out = mutableListOf<String>()
        merged.appendPrefix("9349", out, 12)

        assertEquals(listOf("微信", "威信"), out)
    }

    @Test
    fun hasKeyFallsThroughToLayer() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        val builtin = table(buckets = mapOf("94" to listOf("9466498=终于")))
        val merged = primary.withLayers(listOf(builtin))

        assertTrue(merged.hasKey("934946"))
        assertTrue(merged.hasKey("9466498"))
        assertFalse(merged.hasKey("94664989"))
    }

    @Test
    fun layerWordsRespectMax() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        val builtin = table(buckets = mapOf("93" to listOf("934945=威信")))
        val merged = primary.withLayers(listOf(builtin))

        val out = mutableListOf<String>()
        val added = merged.appendPrefix("9349", out, 1)

        assertEquals(1, added)
        assertEquals(listOf("微信"), out)
    }

    @Test
    fun trimMemoryClearsEveryLayer() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        val builtin = table(buckets = mapOf("93" to listOf("934945=威信")))
        val merged = primary.withLayers(listOf(builtin))

        val out = mutableListOf<String>()
        merged.appendPrefix("9349", out, 12)
        assertEquals(listOf("93", "93"), merged.residentBuckets())

        merged.trimMemory()

        assertTrue(merged.residentBuckets().isEmpty())
        assertTrue(builtin.residentBuckets().isEmpty())
    }

    @Test
    fun layerCountReportsAttachedTables() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        val builtin = table(buckets = mapOf("94" to listOf("9466498=终于")))
        assertEquals(0, primary.layerCount())
        assertEquals(1, primary.withLayers(listOf(builtin)).layerCount())
    }

    @Test(expected = IllegalArgumentException::class)
    fun tableCannotLayerItself() {
        val primary = table(buckets = mapOf("93" to listOf("934946=微信")))
        primary.withLayers(listOf(primary))
    }

    private fun table(buckets: Map<String, List<String>>): NineKeyAll {
        val index = buildString {
            appendLine("#t9-all-idx v1")
            for ((prefix, lines) in buckets) {
                appendLine("bucket=$prefix offset=0 length=32 lines=${lines.size}")
            }
        }
        val source = object : NineKeyAllShardSource {
            override fun lines(offset: Long, length: Int): List<String> =
                buckets.values.flatten()
        }
        return NineKeyAll.forShards(
            index = NineKeyAllIndex.parse(index.lineSequence())!!,
            source = source,
            capacity = 4,
        )
    }
}
