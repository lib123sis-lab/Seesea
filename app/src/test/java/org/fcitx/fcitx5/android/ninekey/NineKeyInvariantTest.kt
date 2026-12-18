/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.fcitx.fcitx5.android.input.keyboard.NineKeySessionBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * PLAN-J #279/#283/#284/#285/#286: invariants that must hold for every shipped asset drop.
 *
 * These tests deliberately do not depend on keyboard widgets. They are cheap enough to run on
 * every commit and are the first line of defence when a table is regenerated or truncated.
 */
class NineKeyInvariantTest {

    private val assets: File by lazy {
        listOf(File("src/main/assets"), File("app/src/main/assets"))
            .firstOrNull { it.isDirectory }
            ?: throw AssertionError("missing assets under ${File(".").absolutePath}")
    }

    private val index: Map<String, List<String>> by lazy {
        NineKeyCandidateRules.parseIndex(asset(INDEX).readLines().asSequence())
    }

    private val full: Map<String, List<String>> by lazy {
        parseEquals(asset(FULL).readLines(), FULL)
    }

    @Test
    fun emptyAndOverlongBuffersNeverProduceCandidates() {
        val empty = NineKeyTable.EMPTY
        assertTrue(
            NineKeyCandidateRules.candidatesFor("", empty, empty, empty).isEmpty()
        )
        assertTrue(
            NineKeyCandidateRules.candidatesFor("9", empty, empty, empty).isEmpty()
        )
        assertTrue(
            NineKeyCandidateRules.candidatesFor("9".repeat(97), empty, empty, empty).isEmpty()
        )

        val buffer = NineKeySessionBuffer()
        assertEquals("", buffer.digits)
        assertFalse(buffer.backspace())
        assertEquals("9", buffer.append('9'))
        assertEquals("95", buffer.append('5'))
        assertEquals("95", buffer.append('x'))
        assertTrue(buffer.backspace())
        assertEquals("9", buffer.digits)
        assertEquals("9", buffer.clear())
        assertTrue(buffer.isEmpty)
    }

    @Test
    fun candidatesOnlyComeFromTheTypedRunOrItsPrefix() {
        val table = NineKeyTable.of(
            mapOf(
                "5259" to listOf("可不可以"),
                "5328539" to listOf("乐不可言", "ke'bu'ke'yan")
            )
        )
        val empty = NineKeyTable.EMPTY
        val candidates = NineKeyCandidateRules.candidatesFor(
            "5259", empty, table, empty, limit = NineKeyCandidateRules.MAX_CANDIDATES
        )
        assertEquals(listOf("可不可以"), candidates)

        // 候选只能来自该数字串在表里的条目；`encodeDigits` 只吃拼音，汉字要回到表里反查。
        candidates.forEach { word ->
            assertTrue("candidate $word leaked into run 5259", word == "可不可以")
        }
    }

    @Test
    fun assetsHaveNoDirtyRowsOrDuplicateKeys() {
        assertTrue(
            "t9-index.txt must stay at least 2 MB",
            asset(INDEX).length() >= 2_000_000L
        )
        assertTrue(
            "t9-full.txt must stay at least 1 MB",
            asset(FULL).length() >= 1_000_000L
        )
        assertTrue("index lost entries", index.size > 50_000)
        assertTrue("full lost entries", full.size > 25_000)

        validateEqualsTable(asset(INDEX).readLines(), INDEX)
        validateEqualsTable(asset(FULL).readLines(), FULL)
        validateTabTable(asset(ABBREV).readLines(), ABBREV, minimumRows = 8)
        validateTabTable(asset(EMOJI).readLines(), EMOJI, minimumRows = 8)
    }

    @Test
    fun descriptorRootAndPinyinHashesMatchDisk() {
        val descriptor = asset("descriptor.json").readText()
        val recorded = HashMap<String, String>()
        val entry = Regex("(?m)^ {8}\"([^\"]+)\": \"([0-9a-f]{0,64})\",?$")
        entry.findAll(descriptor).forEach { match ->
            recorded[match.groupValues[1]] = match.groupValues[2]
        }
        assertTrue("descriptor.json lost entries", recorded.size > 400)

        val root = Regex("\"sha256\"\\s*:\\s*\"([0-9a-f]{64})\"").find(descriptor)
        assertNotNull("descriptor.json has no root sha256", root)
        // Includes directory rows (empty value) exactly like tools/contracts/check-descriptor.mjs:
        // the descriptor hash is defined over every entry, not only files.
        val payload = recorded.entries
            .sortedBy { it.key }
            .joinToString(", ") { it.key + it.value }
        assertEquals(
            "descriptor root sha256 no longer matches its file list",
            root!!.groupValues[1],
            sha256(payload.toByteArray(Charsets.UTF_8))
        )

        val lexicon = asset("lexicon/manifest.json").readText()
        for ((path, name) in listOf(FULL to FULL, "lexicon/full.slx" to "full.slx",
                "lexicon/readings.tsv" to "readings.tsv")) {
            assertTrue("Lexicon hash mismatch: $path", lexicon.contains("\"$name\": \"${sha256(asset(path).readBytes())}\""))
        }
        listOf(INDEX, ABBREV, EMOJI).forEach { path ->
            val expected = recorded[path]
            assertNotNull("descriptor.json does not list $path", expected)
            assertEquals(
                "descriptor hash drift for $path; regenerate descriptor.json",
                expected,
                sha256(asset(path).readBytes())
            )
        }
    }

    private fun validateEqualsTable(lines: List<String>, name: String) {
        val seen = HashSet<String>()
        var rows = 0
        lines.forEachIndexed { number, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            rows++
            val eq = line.indexOf('=')
            assertTrue("$name:${number + 1} has no '='", eq > 0)
            val key = line.substring(0, eq)
            val value = line.substring(eq + 1)
            assertTrue("$name:${number + 1} has no digits", key.isNotEmpty())
            assertTrue("$name:${number + 1} has invalid key $key", key.all { it in '2'..'9' })
            assertTrue("$name:${number + 1} has empty value", value.isNotEmpty())
            value.split('|').forEach { word ->
                assertTrue("$name:${number + 1} has empty word", word.isNotBlank())
            }
            assertTrue("$name has duplicate key $key", seen.add(key))
        }
        assertTrue("$name has too few rows", rows > 1_000)
    }

    private fun validateTabTable(lines: List<String>, name: String, minimumRows: Int) {
        val seen = HashSet<String>()
        var rows = 0
        lines.forEachIndexed { number, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            rows++
            assertEquals("$name:${number + 1} must have exactly one tab", 1, line.count { it == '\t' })
            val key = line.substringBefore('\t')
            val value = line.substringAfter('\t')
            assertTrue("$name:${number + 1} has invalid key $key", key.all { it in '2'..'9' })
            assertTrue("$name:${number + 1} has empty value", value.isNotBlank())
            assertTrue("$name has duplicate key $key", seen.add(key))
        }
        assertTrue("$name lost rows", rows >= minimumRows)
    }

    private fun parseEquals(lines: List<String>, name: String): Map<String, List<String>> {
        val map = LinkedHashMap<String, List<String>>(lines.size)
        lines.forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val eq = line.indexOf('=')
            require(eq > 0) { "$name: bad row $line" }
            map[line.substring(0, eq)] = line.substring(eq + 1).split('|')
        }
        return map
    }

    private fun asset(path: String): File {
        val file = File(assets, path)
        assertTrue("missing asset $path", file.isFile)
        return file
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val INDEX = "usr/share/fcitx5/pinyin/t9-index.txt"
        const val FULL = "usr/share/fcitx5/pinyin/t9-full.txt"
        const val ABBREV = "ninekey/t9-abbrev.tsv"
        const val EMOJI = "ninekey/t9-emoji.tsv"
    }
}
