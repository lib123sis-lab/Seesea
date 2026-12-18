// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateKind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsCandidateSourceTest {

    private fun source(vararg names: String): ContactsCandidateSource =
        ContactsCandidateSource { names.toList() }

    @Test
    fun emptySnapshotReturnsNothing() {
        val source = ContactsCandidateSource { emptyList() }
        assertTrue(source.query("张", 8).isEmpty())
    }

    @Test
    fun prefixMatchesInstalledNames() {
        val hits = source("张三", "张三丰", "李四").query("张", 8)
        assertEquals(listOf("张三", "张三丰"), hits.map { it.text })
        assertTrue(hits.all { it.kind == CandidateKind.CONTACT })
        assertTrue(hits.all { it.source == "contacts" })
    }

    @Test
    fun respectsLimit() {
        val hits = source("张一", "张二", "张三", "张四", "张五").query("张", 2)
        assertEquals(listOf("张一", "张二"), hits.map { it.text })
    }

    @Test
    fun latinPrefixIsCaseInsensitive() {
        val source = source("Tom", "tony", "张三")
        assertEquals(listOf("Tom"), source.query("tom", 8).map { it.text })
        assertEquals(listOf("Tom", "tony"), source.query("TO", 8).map { it.text })
    }

    @Test
    fun emptyPrefixDoesNotReadTheSnapshot() {
        var reads = 0
        val source = ContactsCandidateSource {
            reads++
            listOf("张三")
        }
        assertTrue(source.query("", 8).isEmpty())
        assertTrue(source.query("   ", 8).isEmpty())
        assertEquals(0, reads)
    }

    @Test
    fun nonPositiveLimitReturnsNothing() {
        val source = source("张三")
        assertTrue(source.query("张", 0).isEmpty())
        assertTrue(source.query("张", -5).isEmpty())
    }
}
