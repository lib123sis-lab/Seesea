// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsSuggestionTest {

    private val readings = mapOf(
        '张' to "zhāng",
        '三' to "sān",
        '小' to "xiǎo",
        '明' to "míng",
        '李' to "lǐ",
        '四' to "sì",
        '吕' to "lǚ",
    )

    private fun romanizer(): (String) -> List<String> =
        { name -> ContactNameRomanizer.keys(name, readings) }

    private class FakeRepository(var records: List<ContactRecord>) : ContactsRepository {
        var loads = 0

        override fun load(): List<ContactRecord> {
            loads++
            return records
        }
    }

    private fun suggestion(
        repository: ContactsRepository,
        enabled: Boolean = true,
        permission: Boolean = true,
    ) = ContactsSuggestion(
        repository = repository,
        romanizer = romanizer(),
        enabledProvider = { enabled },
        permissionProvider = { permission },
    )

    private fun contacts(vararg records: ContactRecord) = FakeRepository(records.toList())

    private fun texts(list: List<ContactCandidate>) = list.map { it.text }

    @Test
    fun chineseNamePrefixMatches() {
        val repo = contacts(ContactRecord("张三"))
        val result = suggestion(repo).suggest("张", 5)
        assertEquals(listOf("张三"), texts(result))
        assertEquals(ContactKind.NAME, result.single().kind)
    }

    @Test
    fun fullPinyinAndInitialsMatch() {
        val subject = suggestion(contacts(ContactRecord("张三"), ContactRecord("小明")))
        assertTrue(texts(subject.suggest("zhang", 5)).contains("张三"))
        assertTrue(texts(subject.suggest("zhangsan", 5)).contains("张三"))
        assertTrue(texts(subject.suggest("zs", 5)).contains("张三"))
        assertTrue(texts(subject.suggest("xm", 5)).contains("小明"))
    }

    @Test
    fun umlautIsTypedAsV() {
        assertEquals("lv", ContactNameRomanizer.baseSyllable("lǜ"))
        assertEquals(listOf("lv", "l"), ContactNameRomanizer.keys("吕", readings))
        assertTrue(texts(suggestion(contacts(ContactRecord("吕"))).suggest("lv", 5)).contains("吕"))
    }

    @Test
    fun phonePrefixMatchesAndKeepsOriginalFormat() {
        val repo = contacts(ContactRecord("张三", phones = listOf("138-0013-8000")))
        val result = suggestion(repo).suggest("1380", 5)
        assertEquals(listOf("138-0013-8000"), texts(result))
        assertEquals(ContactKind.PHONE, result.single().kind)
    }

    @Test
    fun phonePrefixNeedsAtLeastThreeDigits() {
        val repo = contacts(ContactRecord("张三", phones = listOf("13800138000")))
        assertTrue(suggestion(repo).suggest("13", 5).isEmpty())
    }

    @Test
    fun emailPrefixMatches() {
        val repo = contacts(ContactRecord("张三", emails = listOf("zhangsan@example.com")))
        val result = suggestion(repo).suggest("zhangsan@", 5)
        assertEquals(listOf("zhangsan@example.com"), texts(result))
        assertEquals(ContactKind.EMAIL, result.single().kind)
    }

    @Test
    fun noPermissionReturnsEmptyWithoutReadingContacts() {
        val repo = contacts(ContactRecord("张三"))
        val subject = suggestion(repo, permission = false)
        assertTrue(subject.suggest("张", 5).isEmpty())
        assertEquals(0, repo.loads)
        assertEquals(false, subject.isLoaded())
    }

    @Test
    fun disabledReturnsEmptyWithoutReadingContacts() {
        val repo = contacts(ContactRecord("张三"))
        val subject = suggestion(repo, enabled = false)
        assertTrue(subject.suggest("zs", 5).isEmpty())
        assertEquals(0, repo.loads)
    }

    @Test
    fun duplicateNamesAndNumbersAppearOnce() {
        val repo = contacts(
            ContactRecord("张三", phones = listOf("13800138000")),
            ContactRecord("张三", phones = listOf("13800138000")),
            ContactRecord("李四", phones = listOf("13800138000")),
        )
        val subject = suggestion(repo)
        assertEquals(listOf("张三"), texts(subject.suggest("张", 10)))
        assertEquals(listOf("13800138000"), texts(subject.suggest("138", 10)))
    }

    @Test
    fun limitIsRespected() {
        val repo = contacts(
            ContactRecord("张三"),
            ContactRecord("小明"),
            ContactRecord("李四"),
            ContactRecord("吕"),
        )
        val subject = suggestion(repo)
        assertEquals(2, subject.suggest("l", 2).size)
        assertEquals(1, subject.suggest("l", 1).size)
        assertTrue(subject.suggest("l", 0).isEmpty())
    }

    @Test
    fun limitCapsMixedCandidates() {
        val repo = contacts(
            ContactRecord("张三", phones = listOf("13800138000"), emails = listOf("zhangsan@example.com")),
            ContactRecord("张四", phones = listOf("13900139000")),
        )
        val result = suggestion(repo).suggest("zhang", 1)
        assertEquals(1, result.size)
    }

    @Test
    fun blankInputReturnsEmpty() {
        val subject = suggestion(contacts(ContactRecord("张三")))
        assertTrue(subject.suggest("", 5).isEmpty())
        assertTrue(subject.suggest("   ", 5).isEmpty())
    }

    @Test
    fun cacheAvoidsRepeatedLoadsAndClearCacheReloads() {
        val repo = contacts(ContactRecord("张三"))
        val subject = suggestion(repo)
        subject.suggest("张", 5)
        subject.suggest("zs", 5)
        assertEquals(1, repo.loads)
        subject.clearCache()
        subject.suggest("张", 5)
        assertEquals(2, repo.loads)
    }

    @Test
    fun repositoryFailureReturnsEmptyInsteadOfCrashing() {
        val failing = object : ContactsRepository {
            override fun load(): List<ContactRecord> = throw SecurityException("denied")
        }
        val subject = suggestion(failing)
        assertTrue(subject.suggest("张", 5).isEmpty())
        assertEquals(false, subject.isLoaded())
    }

    @Test
    fun unknownCharactersInNameAreSkipped() {
        val repo = contacts(ContactRecord("张\u9fa5", listOf("10086")))
        val subject = suggestion(repo)
        assertTrue(texts(subject.suggest("zhang", 5)).contains("张\u9fa5"))
        assertTrue(texts(subject.suggest("100", 5)).contains("10086"))
    }

    @Test
    fun latinNameMatchesWholeNameAndInitials() {
        val repo = contacts(ContactRecord("Zhang San", phones = listOf("13800138000")))
        val subject = suggestion(repo)
        assertTrue(texts(subject.suggest("zhangsan", 5)).contains("Zhang San"))
        assertTrue(texts(subject.suggest("zhang", 5)).contains("Zhang San"))
    }

    @Test
    fun noMatchReturnsEmpty() {
        val repo = contacts(ContactRecord("张三", phones = listOf("13800138000")))
        assertTrue(suggestion(repo).suggest("wangwu", 5).isEmpty())
        assertTrue(suggestion(repo).suggest("999", 5).isEmpty())
    }

    @Test
    fun nullLimitOrZeroReturnsEmpty() {
        val repo = contacts(ContactRecord("张三"))
        assertTrue(suggestion(repo).suggest("张", 0).isEmpty())
        assertTrue(suggestion(repo).suggest("张", -1).isEmpty())
    }

    // --- G8 自动填充：只交出值，不交出姓名 ----------------------------------

    @Test
    fun autofillValuesReturnPhonesAndEmailsWithoutNames() {
        val repo = contacts(
            ContactRecord("张三", phones = listOf("13800138000"), emails = listOf("a@example.com")),
            ContactRecord("李四", phones = listOf("13900139000")),
            ContactRecord("王五", emails = listOf("b@example.com")),
        )
        val (phones, emails) = suggestion(repo).autofillValues()
        assertEquals(listOf("13800138000", "13900139000"), phones)
        assertEquals(listOf("a@example.com", "b@example.com"), emails)
        assertTrue((phones + emails).none { it == "张三" || it == "李四" || it == "王五" })
    }

    @Test
    fun autofillValuesHonourPermissionAndDeduplicate() {
        val repo = contacts(
            ContactRecord("张三", phones = listOf("13800138000")),
            ContactRecord("李四", phones = listOf("13800138000")),
        )
        val (phones, emails) = suggestion(repo).autofillValues()
        assertEquals(listOf("13800138000"), phones)
        assertTrue(emails.isEmpty())

        val denied = suggestion(repo, permission = false)
        assertEquals(emptyList<String>() to emptyList<String>(), denied.autofillValues())
    }
}
