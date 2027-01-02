/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateHit
import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.fcitx.fcitx5.android.core.candidates.CandidateQuerySource

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 A：`UnifiedCandidateSource` 是纯 Kotlin 的统一查询入口，这里只验证合并/去重/隔离/截断
 * 四条契约，以及三个薄适配器（学习库/剪贴板/emoji）如何把既有数据映射成 [CandidateHit]。
 *
 * 不涉及 Android：学习库用 `UserCandidateRanker.Entry` 数据类，剪贴板用注入的字符串快照，
 * emoji 用 [NineKeyEmoji.forTests]。HCC 的接线不在本测试范围内。
 */
class UnifiedCandidateSourceTest {

    private class FakeSource(
        override val kind: CandidateKind,
        private val texts: List<String>,
        private val failing: Boolean = false,
        override val source: String = kind.name,
    ) : CandidateQuerySource {
        var calls = 0
            private set

        override fun query(prefix: String, limit: Int): List<CandidateHit> {
            calls++
            if (failing) error("source exploded")
            return texts.take(limit).map { CandidateHit(it, kind, source = source) }
        }
    }

    @Test
    fun mergesSourcesByKindPriority() {
        // 故意按相反顺序传入：合并结果必须按 kind 优先级，而不是列表顺序。
        val source = UnifiedCandidateSource(
            listOf(
                FakeSource(CandidateKind.EMOJI, listOf("😀")),
                FakeSource(CandidateKind.CLIPBOARD, listOf("粘贴")),
                FakeSource(CandidateKind.ENGINE, listOf("engine")),
            ),
            onFailure = { _, _ -> },
        )
        val texts = source.query("a", 10).map { it.text }
        assertEquals(listOf("engine", "粘贴", "😀"), texts)
    }

    @Test
    fun dedupeKeepsHigherPriorityHit() {
        val source = UnifiedCandidateSource(
            listOf(
                FakeSource(CandidateKind.CLIPBOARD, listOf("微信", "复制")),
                FakeSource(CandidateKind.LEARNING, listOf("微信")),
            ),
            onFailure = { _, _ -> },
        )
        val hits = source.query("wei", 10)
        assertEquals(listOf("微信", "复制"), hits.map { it.text })
        // 同一文本只保留优先级更高（数值更小）的那一条。
        assertEquals(CandidateKind.LEARNING, hits.single { it.text == "微信" }.kind)
    }

    @Test
    fun isolatesFailingSource() {
        val failing = FakeSource(CandidateKind.ENGINE, listOf("never"), failing = true)
        val healthy = FakeSource(CandidateKind.CLIPBOARD, listOf("张三"))
        val failures = mutableListOf<String>()
        val source = UnifiedCandidateSource(listOf(failing, healthy)) { broken, error ->
            failures += "${broken.source}:${error.message}"
        }
        assertEquals(listOf("张三"), source.query("z", 10).map { it.text })
        assertEquals(listOf("ENGINE:source exploded"), failures)
    }

    @Test
    fun truncatesToLimit() {
        val source = UnifiedCandidateSource(
            listOf(FakeSource(CandidateKind.NINEKEY_TABLE, listOf("一", "二", "三", "四", "五"))),
            onFailure = { _, _ -> },
        )
        assertEquals(3, source.query("1", 3).size)
    }

    @Test
    fun emptyPrefixReturnsEmptyWithoutTouchingSources() {
        val fake = FakeSource(CandidateKind.ENGINE, listOf("engine"))
        val source = UnifiedCandidateSource(listOf(fake), onFailure = { _, _ -> })
        assertTrue(source.query("", 10).isEmpty())
        assertEquals(0, fake.calls)
    }

    @Test
    fun nonPositiveLimitReturnsEmpty() {
        val fake = FakeSource(CandidateKind.ENGINE, listOf("engine"))
        val source = UnifiedCandidateSource(listOf(fake), onFailure = { _, _ -> })
        assertTrue(source.query("a", 0).isEmpty())
        assertTrue(source.query("a", -5).isEmpty())
        assertEquals(0, fake.calls)
    }

    @Test
    fun explicitPriorityOverridesKindOrder() {
        val lowKindHighPriority = object : CandidateQuerySource {
            override val kind = CandidateKind.EMOJI
            override fun query(prefix: String, limit: Int) =
                listOf(CandidateHit("first", kind, priority = 0, source = "custom"))
        }
        val highKindLowPriority = object : CandidateQuerySource {
            override val kind = CandidateKind.ENGINE
            override fun query(prefix: String, limit: Int) =
                listOf(CandidateHit("second", kind, priority = 99))
        }
        val source = UnifiedCandidateSource(
            listOf(highKindLowPriority, lowKindHighPriority),
            onFailure = { _, _ -> },
        )
        assertEquals(listOf("first", "second"), source.query("a", 10).map { it.text })
    }

    @Test
    fun keepsSameKindOrderStable() {
        val first = FakeSource(CandidateKind.ENGINE, listOf("a1"), source = "engine#1")
        val second = FakeSource(CandidateKind.ENGINE, listOf("a2"), source = "engine#2")
        val source = UnifiedCandidateSource(listOf(first, second), onFailure = { _, _ -> })
        assertEquals(listOf("a1", "a2"), source.query("a", 10).map { it.text })
        assertEquals(listOf("engine#1", "engine#2"), source.sourceNames)
    }

    @Test
    fun learningAdapterSortsByCountThenRecency() {
        val entries = listOf(
            UserCandidateRanker.Entry(code = "weixin", word = "微信", count = 2.0, lastUsedMs = 30L),
            UserCandidateRanker.Entry(code = "weixin", word = "威信", count = 9.0, lastUsedMs = 10L),
            UserCandidateRanker.Entry(code = "weixiao", word = "微笑", count = 2.0, lastUsedMs = 60L),
        )
        val source = LearningCandidateSource({ entries })
        assertEquals(listOf("威信", "微笑", "微信"), source.query("wei", 10).map { it.text })
    }

    @Test
    fun learningAdapterDeduplicatesSameWord() {
        val entries = listOf(
            UserCandidateRanker.Entry("wei", "微信", 1.0, 1L),
            UserCandidateRanker.Entry("weixin", "微信", 5.0, 2L),
        )
        val source = LearningCandidateSource({ entries })
        val hits = source.query("wei", 10)
        assertEquals(listOf("微信"), hits.map { it.text })
    }

    @Test
    fun recentClipboardMatchesSubstringAndDedupes() {
        val source = RecentClipboardSource({ listOf("hello world", "hello", "hello world") })
        assertEquals(listOf("hello world", "hello"), source.query("hello", 10).map { it.text })
        assertTrue(source.query("missing", 10).isEmpty())
        assertEquals(CandidateKind.CLIPBOARD, source.kind)
    }

    @Test
    fun nineKeyEmojiAdapterReadsFirstTwoDigits() {
        val emoji = NineKeyEmoji.forTests(mapOf("43" to listOf("😀", "😁")))
        val source = NineKeyEmojiSource({ emoji })
        assertEquals(listOf("😀", "😁"), source.query("4312", 10).map { it.text })
        assertTrue(source.query("12", 10).isEmpty())
    }
}
