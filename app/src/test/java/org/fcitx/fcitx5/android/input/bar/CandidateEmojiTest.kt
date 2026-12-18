/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.input.picker.PickerData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CandidateEmojiTest {

    /**
     * 二.7 的验收数字：表情池不少于 60 个。
     *
     * 展开网格复用已有的 [PickerData.Emoji]（现有表情窗，不新增弹窗）；九键的
     * `t9-emoji.tsv` 也一并校验，避免两条入口的数字不一致。
     */
    @Test
    fun emojiPickerHasAtLeastSixtyGlyphs() {
        val picker = runCatching { PickerData.Emoji }.getOrNull()
        assumeTrue("PickerData 依赖 Android R，JVM 单测下跳过", picker != null)
        val glyphs = picker!!
            .flatMap { (_, items) -> items.asList() }
            .filterNot { it.startsWith(PickerData.ImageItemPrefix) }
            .distinct()
        assertTrue("表情池应有 60+ 个，实际 ${glyphs.size}", glyphs.size >= 60)
    }

    @Test
    fun nineKeyEmojiAssetHasAtLeastSixtyEntries() {
        val file = File("src/main/assets/ninekey/t9-emoji.tsv")
        assumeTrue("t9-emoji.tsv 不在单测工作目录下", file.isFile)
        val entries = file.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue("t9-emoji.tsv 应有 60+ 条，实际 ${entries.size}", entries.size >= 60)
        // 每行必须仍然可被 NineKeyEmoji 解析（数字编码<TAB>表情）。
        entries.forEach { line ->
            val tab = line.indexOf('\t')
            assertTrue("行格式应为“编码<TAB>表情”: $line", tab > 0 && tab < line.length - 1)
        }
    }

    @Test
    fun entryIndexIsStable() {
        assertEquals(-99_998, CandidateEmoji.ENTRY_INDEX)
        assertTrue(CandidateEmoji.isEntry(CandidateEmoji.ENTRY_INDEX))
        assertTrue(!CandidateEmoji.isEntry(-99_999))
        assertTrue(!CandidateEmoji.isEntry(-100_000))
        assertTrue(!CandidateEmoji.isEntry(0))
    }
}
