/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailLocalSuggestionsTest {

    @Test
    fun surnameAndGivenNameGiveFirstSyllableAndWholeLocalParts() {
        // zhang|wei：唯一一种整串切法 → 首音节 + 整串两种本地部分，都带 @。
        assertEquals(listOf("zhang", "wei"), EmailLocalSuggestions.syllables("zhangwei"))
        assertEquals(listOf("zhang@", "zhangwei@"), EmailLocalSuggestions.suggest("zhangwei"))
    }

    @Test
    fun moreThanTwoSyllablesStillGiveOnlyFirstSyllableAndWhole() {
        assertEquals(listOf("liu", "de", "hua"), EmailLocalSuggestions.syllables("liudehua"))
        assertEquals(listOf("liu@", "liudehua@"), EmailLocalSuggestions.suggest("liudehua"))
        // 张华：zhang|hua 是唯一切法。单字母音节 a/e/o 不收，所以不会被再切成 zhang|hu|a。
        assertEquals(listOf("zhang", "hua"), EmailLocalSuggestions.syllables("zhanghua"))
    }

    @Test
    fun ambiguousSplitIsRefusedInsteadOfPicked() {
        // xian = xian（先）也可以 = xi|an（西安）；两种切法都成立，不替用户选。
        assertNull(EmailLocalSuggestions.syllables("xian"))
        assertTrue(EmailLocalSuggestions.suggest("xian").isEmpty())
    }

    @Test
    fun unsegmentableAndSingleSyllableInputsAreRefused() {
        // zhangw：zhang 之后剩一个 w，不是音节，整串切不动。
        assertNull(EmailLocalSuggestions.syllables("zhangw"))
        assertTrue(EmailLocalSuggestions.suggest("zhangw").isEmpty())
        // zhang 本身就是一个音节，是完整本地部分，已有链路覆盖，不再重复给一条 zhang@。
        assertEquals(listOf("zhang"), EmailLocalSuggestions.syllables("zhang"))
        assertTrue(EmailLocalSuggestions.suggest("zhang").isEmpty())
    }

    @Test
    fun onlyLowercaseLettersQualifyAndOneTrailingAtSignIsTolerated() {
        // 大写、数字、空格、中文都不参与拼音切分：一律空表，不猜。
        assertTrue(EmailLocalSuggestions.suggest("zhang4wei").isEmpty())
        assertTrue(EmailLocalSuggestions.suggest("zhang wei").isEmpty())
        assertTrue(EmailLocalSuggestions.suggest("张伟").isEmpty())
        assertTrue(EmailLocalSuggestions.suggest("ZhangWei").isEmpty())
        // `@` 是立即上屏的，调用方手里可能带着尾随 @；只吞一个。
        assertEquals(listOf("zhang@", "zhangwei@"), EmailLocalSuggestions.suggest("zhangwei@"))
        assertTrue(EmailLocalSuggestions.suggest("zhangwei@@").isEmpty())
    }
}
