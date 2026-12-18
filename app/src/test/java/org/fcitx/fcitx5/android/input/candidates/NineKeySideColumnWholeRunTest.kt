/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpWiring
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 九键左栏（`NineKeySideColumn` 的整句/分段列表）必须拿到整串词候选，而不只是音节拼写。
 *
 * 左栏本身是纯 UI（`NineKeySideColumnLogic` 只决定宽度与标点槽位），候选源由
 * `NineKeySentenceKeyboard` 用 [NineKeyDpWiring.sentences] 产出后喂进来；这里直接断言
 * 这条数据源在真机反馈的两个串上能给出整词。
 */
class NineKeySideColumnWholeRunTest {

    private val assets: File by lazy { assetsDir() }
    private val pinyinDir: File by lazy { File(assets, "usr/share/fcitx5/pinyin") }

    private val fullTable: NineKeyFull by lazy {
        NineKeyFull.parse(File(pinyinDir, "t9-full.txt").readLines().asSequence())
    }

    private val indexTable: NineKeyTable by lazy { loadTable(File(pinyinDir, "t9-index.txt")) }

    private val snapshot: NineKeyLexicon.Snapshot by lazy {
        NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY,
            indexTable,
            NineKeyTable.EMPTY,
            NineKeyTable.EMPTY,
            fullTable,
            NineKeyAll.EMPTY,
        )
    }

    private val charSource: (String) -> List<String> by lazy { loadCharSource() }

    private fun loadCharSource(): (String) -> List<String> {
        val map = HashMap<String, MutableList<String>>()
        File(assets, "ninekey/t9-chars.tsv").forEachLine { line ->
            if (line.isBlank() || line.startsWith("#")) return@forEachLine
            val tab = line.indexOf('\t')
            if (tab > 0) {
                map.getOrPut(line.substring(0, tab)) { ArrayList() }.add(line.substring(tab + 1))
            }
        }
        val frozen = map.mapValues { it.value.toList() }
        return { code: String -> frozen[code].orEmpty() }
    }

    private fun wholeRun(digits: String): List<String> =
        NineKeyDpWiring.sentences(digits, snapshot, charSource).sentences

    @Test
    fun sideColumnShowsWholeRunCandidate() {
        val cases = listOf("9898" to "无语", "944826" to "喜欢")
        cases.forEach { (digits, word) ->
            val out = wholeRun(digits)
            assertTrue("左栏候选源 $digits 应含整词「$word」，实际：$out", out.contains(word))
            assertFalse(
                "左栏候选源 $digits 不应只有音节拼写，实际：$out",
                out.all { it.contains('\'') },
            )
        }
    }

    @Test
    fun sideColumnNeverPublishesNumericSpill() {
        listOf("9898", "944826", "6364636432", "937443853").forEach { digits ->
            val out = wholeRun(digits)
            assertFalse(
                "左栏候选源 $digits 不应出现纯数字串，实际：$out",
                out.any { text -> text.isNotEmpty() && text.all { it.isDigit() } },
            )
        }
    }

    private fun assetsDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = File(dir, "app/src/main/assets")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("app/src/main/assets not found from ${System.getProperty("user.dir")}")
    }

    private fun loadTable(file: File): NineKeyTable {
        val entries = ArrayList<Pair<String, String>>()
        file.forEachLine { line ->
            if (line.isBlank() || line.startsWith("#")) return@forEachLine
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEachLine
            val digits = line.substring(0, eq)
            if (digits.length < 2 || digits.any { it !in '2'..'9' }) return@forEachLine
            line.substring(eq + 1).split('|')
                .filter { it.isNotBlank() }
                .forEach { word -> entries.add(digits to word) }
        }
        return NineKeyTable.of(entries.asSequence())
    }
}
