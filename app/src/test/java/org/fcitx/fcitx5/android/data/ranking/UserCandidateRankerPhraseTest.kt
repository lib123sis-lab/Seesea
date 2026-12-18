/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 半截提交的合并学习。
 *
 * 现场：打 chenlong 选「陈」，之后再打 隆，用户以为输入法记住了「陈隆」，
 * 但 usage.tsv 里只有 `chenlong → 陈`——整串码挂在一个字上，真词反而进不了库。
 */
class UserCandidateRankerPhraseTest {

    private class MemoryStorage(var content: String? = null) : UserCandidateRanker.Storage {
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
        }
    }

    private var now = 10_000L
    private val storage = MemoryStorage()
    private val ranker = UserCandidateRanker(storage, clock = { now })

    private fun row(code: String, word: String) =
        ranker.entries().firstOrNull { it.code == code && it.word == word }

    @Test
    fun aSingleCharacterStillKeepsItsLiteralRow() {
        ranker.record("陈", "chenlong", UserCandidateRanker.Kind.SELECT)
        // 契约（2026-12-03 修订）：单字 + 多音节码在结构上无法区分「前半截」和「整串选单字」，
        // 所以字面事件照常入库（不丢数据），半截提交另存一份，补齐时再补一条整词。
        // 原先断言「不该以 chenlong 的身份入库」会让「你」+「nihao」这类正常选择也消失。
        assertNotNull("字面事件必须入库，否则正常选字会丢", row("chenlong", "陈"))
    }

    @Test
    fun theNextCharacterCompletesThePhrase() {
        ranker.record("陈", "chenlong", UserCandidateRanker.Kind.SELECT)
        now += 1_200L
        ranker.record("隆", "long", UserCandidateRanker.Kind.SELECT)

        val joined = row("chenlong", "陈隆")
        assertNotNull("两个字补齐同一个码后应合成一条词组", joined)
        assertTrue(joined!!.count >= 1.0)
    }

    @Test
    fun aLongGapDoesNotGlueTwoUnrelatedCharacters() {
        ranker.record("陈", "chenlong", UserCandidateRanker.Kind.SELECT)
        now += 30_000L
        ranker.record("隆", "long", UserCandidateRanker.Kind.SELECT)
        assertNull(row("chenlong", "陈隆"))
    }

    @Test
    fun aWholeWordCommitIsRecordedAsIs() {
        ranker.record("陈隆", "chenlong", UserCandidateRanker.Kind.SELECT)
        val row = row("chenlong", "陈隆")
        assertNotNull(row)
        assertEquals(1.0, row!!.count, 1e-6)
    }

    @Test
    fun shortCodesAreNeverTreatedAsPartial() {
        // 单音节码（ni/sh/wo）选单字是正常提交，不能被扣住。
        ranker.record("你", "ni", UserCandidateRanker.Kind.SELECT)
        assertNotNull(row("ni", "你"))
    }

    @Test
    fun theJoinedPhraseKeepsBumpingOnRepeat() {
        ranker.record("陈", "chenlong", UserCandidateRanker.Kind.SELECT)
        now += 800L
        ranker.record("隆", "long", UserCandidateRanker.Kind.SELECT)
        val first = row("chenlong", "陈隆")!!.count

        now += 60_000L
        ranker.record("陈隆", "chenlong", UserCandidateRanker.Kind.SELECT)
        assertTrue(row("chenlong", "陈隆")!!.count > first)
    }
}
