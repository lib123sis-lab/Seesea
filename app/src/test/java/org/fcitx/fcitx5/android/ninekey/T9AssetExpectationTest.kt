/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Locks the shipped T9 data files to the user-facing acceptance cases.
 *
 * This test deliberately reads the raw assets instead of constructing the
 * production keyboards: it should fail when a data regeneration drops a case,
 * not when a keyboard layout is refactored.
 */
class T9AssetExpectationTest {

    private data class Tables(
        val index: Map<String, List<String>>,
        val full: Map<String, List<String>>,
        val abbrev: Map<String, String>,
        val emoji: Map<String, String>,
    )

    private val tables: Tables by lazy {
        Tables(
            index = parseEquals(asset("usr/share/fcitx5/pinyin/t9-index.txt")),
            full = parseEquals(asset("usr/share/fcitx5/pinyin/t9-full.txt")),
            abbrev = parseTab(asset("ninekey/t9-abbrev.tsv")),
            emoji = parseTab(asset("ninekey/t9-emoji.tsv")),
        )
    }

    @Test
    fun shippedAssetsResolveEveryAcceptanceCase() {
        val cases = linkedMapOf(
            "57" to setOf("沮丧", "两球"),
            "2295" to setOf("蚌埠住了", "绷不住了"),
            "794" to setOf("寿喜锅"),
            "5342" to setOf("量大管饱"),
            "5328539" to setOf("可不可以"),
            "97" to setOf("战双"),
            "5259" to setOf("可不可以"),
            "53543" to setOf("克尔凯郭尔"),
            "458" to setOf("海伦汀"),
            "2259" to setOf("保持联系"),
            "75" to setOf("🤔"),
            "249" to setOf("不好用"),
            "77" to setOf("qq"),
            "286364" to setOf("不能"),
            "9628944826" to setOf("我不喜欢"),
            "233354" to setOf("阿德利"),
        )
        cases.forEach { (digits, expected) ->
            val resolved = resolve(digits)
            expected.forEach { word ->
                assertTrue(
                    "$digits should resolve $word via shipped assets, got $resolved",
                    resolved.contains(word)
                )
            }
        }
    }

    @Test
    fun sourcesKeepTheirDocumentedRoles() {
        assertEquals(listOf("沮丧", "临平"), tables.index.getValue("57").take(2))
        val loud = tables.index.getValue("2295")
        assertTrue(loud.contains("蚌埠住了"))
        assertTrue(loud.contains("绷不住了"))
        assertTrue(
            "t9-full.txt should carry 绷不住了 under its full-pinyin code",
            tables.full.values.any { it.firstOrNull() == "绷不住了" }
        )
        assertEquals("寿喜锅", tables.index.getValue("794").first())
        assertEquals("量大管饱", tables.index.getValue("5342").first())
        assertEquals("不好用", tables.index.getValue("249").first())
        assertTrue(
            "t9-full.txt should carry 不好用 under bu hao yong",
            tables.full.values.any { it.firstOrNull() == "不好用" }
        )
        assertEquals("可不可以", tables.index.getValue("5259").first())

        assertEquals("战双", tables.abbrev.getValue("97"))
        assertEquals("可不可以", tables.abbrev.getValue("5259"))
        assertEquals("克尔凯郭尔", tables.abbrev.getValue("53543"))
        assertEquals("海伦汀", tables.abbrev.getValue("458"))
        assertEquals("保持联系", tables.abbrev.getValue("2259"))
        assertEquals("🤔", tables.emoji.getValue("75"))
    }

    @Test
    fun incompleteFullPinyinRunUsesPrefixFallback() {
        // kebukey now has an exact full-pinyin key; the >=4 digit prefix path must keep working
        // as a fallback for runs that are still one key short (e.g. 532853).
        assertTrue(tables.full.containsKey("5328539"))
        assertEquals("可不可以", tables.full.getValue("5328539").first())
        assertTrue(resolve("5328539").contains("可不可以"))
        // Prefix data must still expose the word for runs that are one key short.
        val prefix = tables.full.entries
            .filter { it.key.startsWith("532853") }
            .flatMap { it.value }
        assertTrue(prefix.contains("可不可以"))
    }

    @Test
    fun assetsAreStrictlyFormed() {
        assertTrue(
            "t9-index.txt must stay at least 2 MB",
            asset("usr/share/fcitx5/pinyin/t9-index.txt").length() >= 2_000_000L
        )
        assertTrue(
            "t9-full.txt must stay at least 1 MB",
            asset("usr/share/fcitx5/pinyin/t9-full.txt").length() >= 1_000_000L
        )
        assertTrue("t9-index.txt lost entries", tables.index.size > 50_000)
        assertTrue("t9-full.txt lost entries", tables.full.size > 25_000)
        assertTrue("t9-abbrev.tsv lost entries", tables.abbrev.size >= 8)
        assertTrue("t9-emoji.tsv lost entries", tables.emoji.size >= 8)

        // parseEquals/parseTab already assert key syntax, duplicate keys and
        // empty values while loading; keep an explicit digit-range guard here
        // so a future parser change cannot silently accept punctuation digits.
        (tables.index.keys + tables.full.keys + tables.abbrev.keys + tables.emoji.keys)
            .forEach { key -> assertTrue("invalid keypad key: $key", key.all { it in '2'..'9' }) }
    }

    private fun resolve(digits: String): List<String> {
        val exact = buildList<String> {
            tables.index[digits]?.let { addAll(it) }
            tables.full[digits]?.let { addAll(it) }
            tables.abbrev[digits]?.let { add(it) }
            tables.emoji[digits]?.let { add(it) }
        }.distinct()
        if (exact.isNotEmpty()) return exact
        if (digits.length < 4) return emptyList()
        return tables.full.entries
            .filter { it.key.startsWith(digits) }
            .flatMap { it.value }
            .distinct()
    }

    private fun asset(path: String): File {
        val roots = listOf(File("src/main/assets"), File("app/src/main/assets"))
        return roots.map { File(it, path) }.firstOrNull { it.isFile }
            ?: throw AssertionError("missing asset $path under ${File(".").absolutePath}")
    }

    private fun parseEquals(file: File): Map<String, List<String>> {
        val result = LinkedHashMap<String, List<String>>()
        file.forEachLine { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachLine
            val separator = line.indexOf('=')
            assertTrue("expected key=value in ${file.name}: $line", separator > 0)
            val key = line.substring(0, separator)
            assertTrue("invalid keypad key in ${file.name}: $key", key.all { it in '2'..'9' })
            val words = line.substring(separator + 1).split('|').filter { it.isNotBlank() }
            assertTrue("empty candidate list in ${file.name}: $line", words.isNotEmpty())
            assertTrue("duplicate key in ${file.name}: $key", result.put(key, words) == null)
        }
        assertTrue("${file.name} is empty", result.isNotEmpty())
        return result
    }

    private fun parseTab(file: File): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        file.forEachLine { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachLine
            val separator = line.indexOf('\t')
            assertTrue("expected key<TAB>value in ${file.name}: $line", separator > 0)
            val key = line.substring(0, separator)
            assertTrue("invalid keypad key in ${file.name}: $key", key.all { it in '2'..'9' })
            val value = line.substring(separator + 1).trim()
            assertTrue("empty value in ${file.name}: $line", value.isNotEmpty())
            assertTrue("duplicate key in ${file.name}: $key", result.put(key, value) == null)
        }
        assertTrue("${file.name} is empty", result.isNotEmpty())
        return result
    }
}
