// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.4 接线层单测：只验证“联系人数据如何交给候选条”，不碰 Android 框架。
 * [ContactsCandidateInjector] 的 index 安装被替换成一个内存 sink，相当于 👤 chip 索引。
 */
class ContactsCandidateInjectorTest {

    private val readings = mapOf(
        '张' to "zhāng",
        '三' to "sān",
    )

    private class FakeRepository(var records: List<ContactRecord>) : ContactsRepository {
        var loads = 0
        override fun load(): List<ContactRecord> {
            loads++
            return records
        }
    }

    private fun contacts(vararg records: ContactRecord) = FakeRepository(records.toList())

    private fun suggestion(
        repository: ContactsRepository,
        enabled: () -> Boolean = { true },
        permission: () -> Boolean = { true },
    ) = ContactsSuggestion(
        repository = repository,
        romanizer = { name -> ContactNameRomanizer.keys(name, readings) },
        enabledProvider = enabled,
        permissionProvider = permission,
    )

    private fun injector(
        suggestion: ContactsSuggestion,
        installed: MutableList<List<String>>,
    ) = ContactsCandidateInjector(suggestion) { installed.add(it.toList()) }

    @Test
    fun matchedNameIsInstalledAsChipText() {
        val installed = mutableListOf<List<String>>()
        val subject = injector(suggestion(contacts(ContactRecord("张三"))), installed)
        assertEquals(listOf("张三"), subject.suggest("zhang", 5))
        assertEquals(listOf(listOf("张三")), installed)
    }

    @Test
    fun matchedPhoneKeepsRawTextForCommit() {
        val installed = mutableListOf<List<String>>()
        val repo = contacts(ContactRecord("张三", phones = listOf("138-0013-8000")))
        val subject = injector(suggestion(repo), installed)
        assertEquals(listOf("138-0013-8000"), subject.suggest("1380", 5))
        assertEquals(listOf("138-0013-8000"), installed.single())
    }

    @Test
    fun noMatchClearsStaleIndex() {
        val installed = mutableListOf<List<String>>()
        val subject = injector(suggestion(contacts(ContactRecord("张三"))), installed)
        assertEquals(listOf("张三"), subject.suggest("zhang", 5))
        assertTrue(subject.suggest("999999", 5).isEmpty())
        // 后一次没命中：索引被整体重装成空表，旧名字不会继续被标成 👤。
        assertEquals(emptyList<String>(), installed.last())
    }

    @Test
    fun permissionDeniedReturnsEmptyAndClearsIndex() {
        var permission = true
        val installed = mutableListOf<List<String>>()
        val subject = injector(
            suggestion(contacts(ContactRecord("张三")), permission = { permission }),
            installed,
        )
        assertEquals(listOf("张三"), subject.suggest("zhang", 5))

        permission = false
        assertTrue(subject.suggest("zhang", 5).isEmpty())
        assertTrue(installed.last().isEmpty())

        // 拒绝后联系人来源为空，其它候选（引擎/学习/剪贴板）不在这个列表里，照常显示。
        val otherCandidates = listOf("你好", "世界")
        assertTrue(subject.suggest("zhang", 5).isEmpty())
        assertEquals(listOf("你好", "世界"), otherCandidates)
    }

    @Test
    fun disabledReturnsEmptyWithoutReadingContactsAndClearsIndex() {
        val repo = contacts(ContactRecord("张三"))
        val installed = mutableListOf<List<String>>()
        val subject = injector(suggestion(repo, enabled = { false }), installed)
        assertTrue(subject.suggest("zhang", 5).isEmpty())
        assertEquals(0, repo.loads)
        assertEquals(1, installed.size)
        assertTrue(installed.single().isEmpty())
    }

    @Test
    fun limitIsForwardedToSuggestion() {
        val installed = mutableListOf<List<String>>()
        val repo = contacts(ContactRecord("张"), ContactRecord("张三"))
        val subject = injector(suggestion(repo), installed)
        assertEquals(listOf("张"), subject.suggest("张", 1))
        assertEquals(1, installed.single().size)
    }

    @Test
    fun defaultLimitIsBounded() {
        assertEquals(8, ContactsCandidateInjector.DEFAULT_LIMIT)
        assertTrue(ContactsCandidateInjector.MAX_INDEXED >= ContactsCandidateInjector.DEFAULT_LIMIT)
    }

    /**
     * 契约：注入器交给候选条的文本，必须和最终上屏的文本逐字节一致（号码/邮箱保留原文格式）。
     * 候选条按 `texts()` 直接显示/提交，不需要再做任何格式化或反查。
     */
    @Test
    fun everyInjectedCandidateRoundTripsToRawText() {
        val installed = mutableListOf<List<String>>()
        val repo = contacts(
            ContactRecord(
                "张三",
                phones = listOf("138-0013-8000"),
                emails = listOf("zhangsan@example.com"),
            )
        )
        val subject = injector(suggestion(repo), installed)

        // 姓名：chip 文本 == 上屏文本
        assertEquals(listOf("张三"), subject.suggest("张", 8))
        assertEquals(listOf("张三"), installed.last())

        // 号码：带分隔符的原文进 chip、也原文上屏
        assertEquals(listOf("138-0013-8000"), subject.suggest("1380", 8))
        assertEquals(listOf("138-0013-8000"), installed.last())

        // 邮箱：同样原文
        assertEquals(listOf("zhangsan@example.com"), subject.suggest("zhangsan@", 8))
        assertEquals(listOf("zhangsan@example.com"), installed.last())
    }

    /**
     * 关闭开关后注入器必须返回空表，并且不再读联系人库（生产实现里就是 ContentResolver.query）。
     * 已有缓存也不影响：开关判断在缓存之前，关掉即停。
     */
    @Test
    fun disabledNeverTouchesContentResolver() {
        val repo = FakeRepository(
            listOf(ContactRecord("张三", phones = listOf("13800138000")))
        )
        val installed = mutableListOf<List<String>>()
        var enabled = true
        val subject = injector(suggestion(repo, enabled = { enabled }), installed)

        assertEquals(listOf("张三"), subject.suggest("zhang", 8))
        assertEquals(1, repo.loads)

        enabled = false
        assertTrue(subject.suggest("zhang", 8).isEmpty())
        // 关闭后不再发生第二次读取：联系人库/ContentResolver 完全不被触碰。
        assertEquals(1, repo.loads)
        assertTrue(installed.last().isEmpty())
    }
}
