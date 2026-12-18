/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailDomainSuggestionsTest {

    @Test
    fun atSignAfterAsciiLocalPartOffersFullAddresses() {
        val chips = EmailDomainSuggestions.chips("zhang@")
        assertEquals(EmailDomainSuggestions.MAX_DOMAINS, chips.size)
        assertEquals("zhang@qq.com", chips.first())
        assertTrue(chips.none { it.startsWith("@") })
    }

    @Test
    fun secondCharacterStopsTheSuggestions() {
        // 用户开始自己收窄了，这时再弹一排后缀会盖住真正的候选。
        assertTrue(EmailDomainSuggestions.chips("zhang@q").isEmpty())
        assertTrue(EmailDomainSuggestions.chips("zhang@qq.com").isEmpty())
    }

    @Test
    fun emptyLocalPartOffersNothing() {
        assertTrue(EmailDomainSuggestions.chips("@").isEmpty())
    }

    @Test
    fun chineseLocalPartIsNotAnEmail() {
        // 「你好@」是九键中文输入，不是邮箱；这类串不该被一排地址占满候选条。
        assertTrue(EmailDomainSuggestions.chips("你好@").isEmpty())
        assertNull(EmailDomainSuggestions.localPart("你好@"))
    }

    @Test
    fun localPartRejectsSpacesAndOverlong() {
        assertNull(EmailDomainSuggestions.localPart("a b@"))
        assertNull(EmailDomainSuggestions.localPart("a".repeat(65) + "@"))
    }

    @Test
    fun everyChipEndsWithTheLocalPartAndAnAtSign() {
        val chips = EmailDomainSuggestions.chips("li.lei@")
        assertTrue(chips.isNotEmpty())
        assertTrue(chips.all { it.startsWith("li.lei@") })
        assertEquals(chips.size, chips.distinct().size)
    }

    @Test
    fun committedChipsAreTopEightInMainstreamOrder() {
        EmailDomainSuggestions.clearArmed()
        EmailDomainSuggestions.noteCommitted("@")
        try {
            assertEquals(
                listOf(
                    "qq.com",
                    "gmail.com",
                    "163.com",
                    "outlook.com",
                    "126.com",
                    "hotmail.com",
                    "icloud.com",
                    "yahoo.com",
                ),
                EmailDomainSuggestions.committedChips(),
            )
        } finally {
            EmailDomainSuggestions.clearArmed()
        }
    }

    @Test
    fun committedChipsStopAtEightAndHideLongTailDomains() {
        EmailDomainSuggestions.clearArmed()
        EmailDomainSuggestions.noteCommitted("@")
        try {
            val chips = EmailDomainSuggestions.committedChips()
            assertEquals(EmailDomainSuggestions.MAX_DOMAINS, chips.size)
            assertTrue(chips.none { it == "sina.com" || it == "sohu.com" || it == "me.com" })
        } finally {
            EmailDomainSuggestions.clearArmed()
        }
    }

    @Test
    fun committedChipsAreEmptyBeforeAtSignIsCommitted() {
        EmailDomainSuggestions.clearArmed()
        assertTrue(EmailDomainSuggestions.committedChips().isEmpty())
    }

    @Test
    fun preeditChipsUseTheSameTopEightOrder() {
        val chips = EmailDomainSuggestions.chips("zhang@").map { it.substringAfter("@") }
        assertEquals(EmailDomainSuggestions.MAX_DOMAINS, chips.size)
        assertEquals("qq.com", chips[0])
        assertEquals("gmail.com", chips[1])
        assertEquals("163.com", chips[2])
        assertEquals("outlook.com", chips[3])
        assertEquals("yahoo.com", chips[7])
    }
}
