// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.data.dict.UserDictEntry
import org.fcitx.fcitx5.android.data.dict.UserDictStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalDictionaryImportTest {
    private fun read(bytes: ByteArray): List<UserDictEntry> {
        val source = java.io.File.createTempFile("dictionary-", ".txt")
        try {
            source.writeBytes(bytes)
            return buildList { PersonalDictionaryImport.read(source) { add(it) } }
        } finally {
            source.delete()
        }
    }

    @Test fun unicodeAndLegacyFilesUseTheSameNormalizedCodes() {
        val text = "中国\tzhong1 guo2\r\n女儿\tnü'er"
        val expected = listOf(UserDictEntry("中国", "zhongguo"), UserDictEntry("女儿", "nver"))
        for (encoding in listOf("UTF-8", "UTF-16", "GBK", "GB18030")) {
            assertEquals(encoding, expected, read(text.toByteArray(charset(encoding))))
        }
        assertEquals(expected, read(("\uFEFF" + text).toByteArray(Charsets.UTF_16LE)))
        assertEquals("lvxing", PersonalDictionaryImport.normalizePinyin(" Lǚ Xíng "))
        assertEquals("xian", PersonalDictionaryImport.normalizePinyin("Xi’An"))
    }

    @Test fun rimeFrequencyIsNotACandidatePositionAndCsvPreservesCommas() {
        val rime = "---\nname: example\n...\n重庆\tchong qing\t13000\n"
        assertEquals(UserDictEntry("重庆", "chongqing", 99), read(rime.toByteArray()).single())
        val csv = "\"你好,朋友\",nihao,2,\"hello, friend\""
        assertEquals(UserDictEntry("你好,朋友", "nihao", translation = "hello, friend", position = 2),
            read(csv.toByteArray()).single())
    }

    @Test fun brokenMarkedEncodingsAndIncompleteHeadersFail() {
        for (bytes in listOf(
            "\uFEFF你好\tnihao".toByteArray() + 0xc3.toByte(),
            "\uFEFF你好\tnihao".toByteArray(Charsets.UTF_16LE) + 0x61.toByte(),
            "---\nname: incomplete\n".toByteArray(),
            "\"unterminated,code".toByteArray(),
            byteArrayOf(0x50, 0x4b, 3, 4)
        )) check(runCatching { read(bytes) }.isFailure)
    }

    @Test fun readsLegacyRowsRanksAndLongPhrasesWithoutChangingPronunciations() {
        val phrase = "您好，请稍等！".repeat(12)
        val rows = PersonalDictionaryImport.parse(
            "\uFEFF# 文件\r\n行家\thangjia\r\n行家\txingjia\t2\texpert\n\n$phrase\tdd\t99"
        )
        assertEquals(listOf(
            UserDictEntry("行家", "hangjia"),
            UserDictEntry("行家", "xingjia", translation = "expert", position = 2),
            UserDictEntry(phrase, "dd", position = 99)
        ), rows)
    }

    @Test fun invalidPositionsAreSkippedInsteadOfSilentlyBecomingAutomatic() {
        val rows = PersonalDictionaryImport.parse("自然\tzr\t\n错位\tcw\t0\n越界\tyj\t100\n非数字\tfsz\txyz")
        assertNull(rows.first().position)
        assertEquals(listOf(0, 100, 0), rows.drop(1).map { it.position })
        for (entry in rows.drop(1)) {
            check(runCatching { UserDictStore.validateWeight(requireNotNull(entry.position)) }.isFailure)
        }
    }
}
