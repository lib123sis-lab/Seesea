/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyInitialsHintTest {

    private val pinyin = mapOf(
        "不好用" to "bu'hao'yong",
        "滨海湾" to "bin'hai'wan",
        "爱国者" to "ai'guo'zhe",
        "三水" to "san'shui",
        "三穗" to "san'sui",
        "三球" to "san'qiu",
        "三跑" to "san'pao",
        "乔迁" to "qiao'qian",
        "乳山" to "ru'shan",
    )

    private val lookup: (String) -> String? = { pinyin[it] }

    @Test
    fun `derives one group per candidate word in candidate order`() {
        assertEquals(
            listOf("bhy", "bhw", "agz"),
            NineKeyInitialsHint.fromCandidates(
                listOf("不好用", "滨海湾", "爱国者"),
                lookup,
            )
        )
    }

    @Test
    fun `dedupes groups and stops at three`() {
        assertEquals(
            listOf("bhy", "agz", "ss"),
            NineKeyInitialsHint.fromCandidates(
                listOf("不好用", "不好用", "爱国者", "三水", "乔迁"),
                lookup,
            )
        )
    }

    @Test
    fun `skips words without pinyin`() {
        assertEquals(
            listOf("qq"),
            NineKeyInitialsHint.fromCandidates(listOf("不在词表里的词", "乔迁"), lookup)
        )
    }

    @Test
    fun `compact initials tolerate case and stray apostrophes`() {
        assertEquals("qq", NineKeyInitialsHint.compactInitials("Qiao'Qian"))
        assertEquals("bh", NineKeyInitialsHint.compactInitials("bu''hao"))
        assertEquals("", NineKeyInitialsHint.compactInitials(""))
    }

    @Test
    fun `repeated run promotes repeated groups`() {
        val hints = listOf("ss", "sq", "sp", "qq", "rs")
        assertEquals(
            listOf("ss", "qq", "sq", "sp", "rs"),
            NineKeyInitialsHint.prioritize(hints, "77")
        )
        // A mixed run (249) keeps the candidate order untouched.
        assertEquals(hints, NineKeyInitialsHint.prioritize(hints, "249"))
    }

    @Test
    fun `repeated run still surfaces qq when the first candidates spell ss`() {
        val words = listOf("三水", "三球", "三跑", "乔迁", "乳山")
        assertEquals(
            listOf("ss", "qq", "sq"),
            NineKeyInitialsHint.forRun(words, "77", lookup)
        )
    }

    @Test
    fun `forRun keeps candidate order for a mixed run`() {
        assertEquals(
            listOf("bhy", "bhw", "agz"),
            NineKeyInitialsHint.forRun(listOf("不好用", "滨海湾", "爱国者"), "249", lookup)
        )
    }

    @Test
    fun `repeated run promotes words whose initials are a repetition`() {
        val words = listOf("三水", "三跑", "乔迁", "乳山")
        assertEquals(
            listOf("三水", "乔迁", "三跑", "乳山"),
            NineKeyInitialsHint.preferRepeatedCandidates(words, "77", lookup)
        )
        assertEquals(words, NineKeyInitialsHint.preferRepeatedCandidates(words, "249", lookup))
    }

    @Test
    fun `repeated run promotes each repetition group only once`() {
        val words = listOf("三水", "三穗", "三球", "乔迁")
        // 三水 and 三穗 are both `ss`; only the first one is promoted for that group.
        assertEquals(
            listOf("三水", "乔迁", "三穗", "三球"),
            NineKeyInitialsHint.preferRepeatedCandidates(words, "77", lookup)
        )
    }
}
