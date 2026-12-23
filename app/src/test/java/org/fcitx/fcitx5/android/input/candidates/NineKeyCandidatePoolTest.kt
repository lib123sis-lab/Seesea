/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B（九键候选池作废 / 左列重算 / 短 buffer 规则）的纯 JVM 单元测试。
 *
 * 这里只测「输入指纹 → 池」与「短串规则」这两层纯逻辑：键盘侧的 publish 只是把 stamp 与
 * 旧池比对后决定重算，没有 Android 依赖，可以在 JVM 上直接跑。
 */
class NineKeyCandidatePoolTest {

    private fun stamp(
        buffer: String = "98",
        generation: Int = 3,
        indexSize: Int = 10,
        pickedSplit: String? = null,
        pickedReading: String? = null,
        dpBuffer: String? = null,
        planRevision: Long = 0L,
        hiddenIdentity: Int = 7,
    ): String = NineKeyCandidatePoolStamp.of(
        buffer = buffer,
        generation = generation,
        indexSize = indexSize,
        fullSize = 20,
        selectedSegmentation = 0,
        selectedLetter = -1,
        pickedInitials = null,
        pickedReading = pickedReading,
        pickedSplit = pickedSplit,
        hiddenIdentity = hiddenIdentity,
        usageRevision = 1,
        dpBuffer = dpBuffer,
        dpSize = 0,
        planRevision = planRevision,
    )

    @Test fun lateSegmentPlanRefreshesGridEvenIfSentenceCountIsUnchanged() {
        assertNotEquals(stamp(planRevision = 1), stamp(planRevision = 2))
    }

    private fun pool(stamp: String, words: List<String> = listOf("无语")) = NineKeyCandidatePool(
        stamp = stamp,
        words = words,
    )

    @Test
    fun bufferChangeInvalidatesTheStamp() {
        assertNotEquals(stamp(buffer = "98"), stamp(buffer = "982"))
    }

    @Test
    fun pickedSplitChangeInvalidatesTheStamp() {
        // 左列点选 `gan ba` / `gao ba` 是两档不同的输入：池必须重算，不能只过滤旧池。
        assertNotEquals(stamp(), stamp(pickedSplit = "gan ba"))
        assertNotEquals(stamp(pickedSplit = "gan ba"), stamp(pickedSplit = "gao ba"))
        assertNotEquals(stamp(pickedSplit = "gan ba"), stamp(pickedReading = "ganba"))
        // 同一组输入重复发布仍然复用同一池。
        assertEquals(stamp(pickedSplit = "gan ba"), stamp(pickedSplit = "gan ba"))
    }

    @Test
    fun lexiconGenerationChangeInvalidatesTheStamp() {
        assertNotEquals(stamp(generation = 3), stamp(generation = 4))
        assertNotEquals(stamp(indexSize = 10), stamp(indexSize = 11))
    }

    @Test
    fun storeThenInvalidateDropsThePool() {
        val store = NineKeyCandidatePoolStore()
        val key = stamp()
        store.store(pool(key))
        assertTrue(store.stampMatches(key))
        assertTrue(store.invalidate())
        assertNull(store.pool)
        assertFalse(store.stampMatches(key))
        // 已经空了再作废，返回 false，避免调用方误以为丢了东西。
        assertFalse(store.invalidate())
    }

    @Test
    fun aNewStampCannotReuseTheOldPool() {
        val store = NineKeyCandidatePoolStore()
        store.store(pool(stamp(buffer = "98")))
        val next = stamp(buffer = "982")
        assertFalse(store.stampMatches(next))
        // 键变了必须整池重算：旧池仍然是 98 的词，不能拿来当 982 的答案。
        assertEquals(listOf("无语"), store.pool?.words)
        store.store(pool(next, listOf("无语言")))
        assertTrue(store.stampMatches(next))
        assertEquals(listOf("无语言"), store.pool?.words)
    }

    @Test
    fun stripWordsKeepWordsBeforeEmojiAndChips() {
        val value = NineKeyCandidatePool(
            stamp = "s",
            words = listOf("无语", "无雨"),
            emoji = listOf("🤔"),
            literalLabel = "原样上屏：98",
            formatChips = listOf("98"),
        )
        assertEquals(listOf("无语", "无雨", "🤔", "原样上屏：98", "98"), value.stripWords())
        assertFalse(value.isEmpty)
    }

    @Test
    fun emptyPoolReportsEmpty() {
        assertTrue(NineKeyCandidatePool(stamp = "s", words = emptyList()).isEmpty)
        // 只有分段 chip、没有词，也算「条上还有东西」。
        assertFalse(
            NineKeyCandidatePool(stamp = "s", words = emptyList(), segmentChips = listOf("分")).isEmpty
        )
    }

    private fun indexTable() = NineKeyTable.of(
        sequenceOf(
            "28" to "不",
            "282" to "不二",
            "64" to "你好",
        )
    )

    @Test
    fun singleDigitWordsAreCappedAtTwo() {
        val words = NineKeyCandidateRules.singleDigitWords(indexTable(), "2")
        assertEquals(NineKeyCandidateRules.SINGLE_DIGIT_WORD_LIMIT, 2)
        assertTrue(words.isNotEmpty())
        assertTrue(words.size <= 2)
    }

    @Test
    fun singleDigitWordsIgnoreLongerBuffers() {
        assertTrue(NineKeyCandidateRules.singleDigitWords(indexTable(), "28").isEmpty())
    }

    @Test
    fun indexBucketIsQueriedForTwoDigitRuns() {
        assertEquals(listOf("不"), NineKeyCandidateRules.indexBucketWords(indexTable(), "28"))
        assertTrue(NineKeyCandidateRules.indexBucketWords(indexTable(), "99").isEmpty())
    }

    @Test
    fun indexBucketIsRequiredUpToTwoDigits() {
        assertTrue(NineKeyCandidateRules.needsIndexBucket("2"))
        assertTrue(NineKeyCandidateRules.needsIndexBucket("28"))
        assertFalse(NineKeyCandidateRules.needsIndexBucket("282"))
    }
}
