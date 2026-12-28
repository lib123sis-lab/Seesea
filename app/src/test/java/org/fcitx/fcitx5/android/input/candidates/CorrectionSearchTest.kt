// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CorrectionSearchTest {
    private val none: (Int, Char) -> Int = { _, _ -> 0 }
    private val phrase = "我明天去上班"
    private val full = "womingtianqushangban"
    private val fixture = CorrectionSearch(sequenceOf(
        "$phrase\two'ming'tian'qu'shang'ban", "没有\tmei'you", "津津有味\tjin'jin'you'wei",
        "收益\tshou'yi", "受益\tshou'yi", "你好\tni'hao"))
    private fun check(code: String, word: String, edits: Int) {
        val result = fixture.find(code, none).first()
        assertEquals(code, word, result.word)
        assertEquals(code, edits, result.edits)
    }

    @Test fun competitionAndPositionCoverage() {
        for (i in full.indices) {
            check(full.replaceRange(i, i+1, "x"), phrase, 1)
            check(full.removeRange(i, i+1), phrase, 1)
            check(full.take(i) + full[i] + full.drop(i), phrase, 1)
            if (i > 0 && full[i] != full[i-1])
                check(full.take(i-1) + full[i] + full[i-1] + full.drop(i+1), phrase, 1)
        }
        check("womngtanqushangbn", phrase, 3)
        check("womingtiqnqushangbqn", phrase, 2)
        check(full.take(8) + "iii" + full.drop(8), phrase, 3)
        check(full.removeRange(7, 10), phrase, 3)
        check("woimngtainquhsangban", phrase, 3)
        check("meiyuo", "没有", 1)
        check("meiyyou", "没有", 1)
        check("meiyiu", "没有", 1)
    }

    @Test fun shortAndMixedReadingsAndDigits() {
        check("jjtw", "津津有味", 1)
        check("jinjtw", "津津有味", 1)
        check("jjywie", "津津有味", 1)
        check("wmtqsn", phrase, 1)
        check("womtxsb", phrase, 1)
        val digits = NineKeyCandidateRules.encodeDigits(full)
        check(digits.removeRange(2, 4), phrase, 2)
        check(digits.dropLast(1) + "99", phrase, 2)
        assertTrue(fixture.find("12a", none).isEmpty())
        assertTrue(fixture.find("ni", none).isEmpty())
        assertTrue(fixture.find(full, none).none { it.strong || it.word == phrase })
        assertTrue(fixture.find("jjyw", none).none { it.strong || it.word == "津津有味" })
    }

    @Test fun questionBoundariesAndDynamicBudget() {
        check("womingtiqnqushangbqnma", phrase + "吗", 2)
        check("qingwenwomingtiqnqushangbqn", "请问" + phrase, 2)
        val hit = fixture.find("qingwenwomingtiqnqushangbqn", none).first()
        assertEquals('q', "qingwenwomingtiqnqushangbqn"[hit.substitutions.first()/128])
        for ((n, expected) in listOf(2 to 0, 3 to 1, 6 to 2, 11 to 3, 36 to 4))
            assertEquals(expected, CorrectionSearch.budget(n))
        val doubled = CorrectionSearch(sequenceOf(phrase + phrase +
            "\two'ming'tian'qu'shang'ban'wo'ming'tian'qu'shang'ban"))
        assertEquals(4, doubled.find("womingtiqnqushangbqn".repeat(2), none).first().edits)
        assertTrue(fixture.find("mxyxo", none).isEmpty())
    }

    @Test fun contextSurvivesComposingTextAndDisambiguatesAllThreeSlipTypes() {
        for (typed in listOf("shouui", "shoui", "shouyyi")) {
            for ((cue, word) in listOf("投资" to "收益", "从中" to "受益")) {
                val previous = AdaptiveCorrection.previousContext(cue + "  " + typed)
                assertEquals(word, fixture.find(typed, none, previous).first().word)
            }
        }
        assertEquals("从中", AdaptiveCorrection.previousContext("从中 wo'ming'tian'qu'shang'ban"))
        assertNull(AdaptiveCorrection.previousContext("投资\nshouui"))
    }

    @Test fun contextAndLearningOnlyBreakPlausibleTies() {
        val ambiguous = fixture.find("shouui", none)
        assertFalse(ambiguous.first().strong)
        assertEquals("受益", fixture.find("shouui", none, "从中").first().word)
        assertEquals("收益", fixture.find("shouui", none, "投资").first().word)
        val slip = fixture.find("meiyiu", none).first()
        assertEquals(listOf(4 * 128 + 'o'.code), slip.substitutions)
        assertTrue(fixture.find("meiyuo", none).first().substitutions.isEmpty())
        assertTrue(fixture.find("meiyyou", none).first().substitutions.isEmpty())
        val weight = AdaptiveCorrection.preference(5)
        assertEquals(0, AdaptiveCorrection.preference(1))
        assertEquals(12, AdaptiveCorrection.preference(123))
        assertTrue(fixture.find("meiyiu", { _, _ -> weight }).first().score > slip.score)
    }

    @Test fun exactReadingsAndInitialsDoNotSeedUnrelatedCorrections() {
        val rows = sequenceOf(
            "我爱你\two'ai'ni", "我爱我\two'ai'wo", "我也爱你\two'ye'ai'ni",
            "津津有味\tjin'jin'you'wei", "几内亚湾\tji'nei'ya'wan")
        val db = CorrectionSearch(rows)
        for (code in listOf("woaini", "jjyw")) {
            assertTrue(code, db.find(code, none).isEmpty())
        }
        assertEquals("我爱你", db.find("woainii", none).first().word)
    }

    @Test fun transpositionOutranksAnUnrelatedFrequentNeighbor() {
        val db = CorrectionSearch(sequenceOf("没有\tmei'you\t\t\t267", "美国\tmei'guo\t\t\t242"))
        val result = db.find("meiyuo", none)
        assertEquals("没有", result.first().word)
        assertTrue(result.first().strong)
        assertTrue(result.first().substitutions.isEmpty())
        assertEquals("美国", db.find("meiyuo", { _, _ -> 18 }).first().word)
    }

    @Test fun aPartialLastSyllableIsNotAStrongDeletion() {
        val db = CorrectionSearch(sequenceOf("你好\tni'hao\t\t\t156", "你好吗\tni'hao'ma\t\t\t4"))
        val partial = db.find("nihaom", none)
        assertEquals("你好吗", partial.first().word)
        assertFalse(partial.any { it.strong && it.word == "你好" })
        assertEquals("你好", db.find("nihaoo", none).first().word)
        assertFalse(db.find("nihaot", none).first().strong)
    }

    @Test fun aSwapRetainsMoreEvidenceThanDroppingAKeyOnATie() {
        val db = CorrectionSearch(sequenceOf("下载\txia'zai", "现在\txian'zai"))
        val hits = db.find("xiaznai", none)
        assertEquals(listOf("现在", "下载"), hits.map { it.word })
        assertFalse(hits.first().strong)
    }

    @Test fun loneDistantReplacementStaysAChoiceNotAnOverride() {
        val db = CorrectionSearch(sequenceOf("怎样\tzen'yang\t\t\t250"))
        assertFalse(db.find("zenmang", none).single().strong)
        assertTrue(db.find("zenmang", { _, _ -> 12 }).single().strong)
    }

    @Test fun shortMultipleEditsNeedCorroboration() {
        val db = CorrectionSearch(sequenceOf("努比亚\tnu'bi'ya", "麻烦你\tma'fan'ni", "我明天去上班\two'ming'tian'qu'shang'ban"))
        for (code in listOf("nibiye", "mawanyi")) {
            assertTrue(code, db.find(code, none).isEmpty())
        }
        assertEquals("努比亚", db.find("nibiye", { i, _ -> if (i == 1) 18 else 0 }).first().word)
        assertEquals(phrase, db.find("womingtiqnqushangbqn", none).first().word)
    }

    @Test fun boundedAndCancellableOnShippingDictionary() {
        val rows = File("src/main/assets/lexicon/readings.tsv").readLines()
        val db = CorrectionSearch(rows.asSequence())
        var cancelled = false
        try { db.find("womingtiqnqushangbqn", none) { throw InterruptedException() } }
        catch (_: InterruptedException) { cancelled = true }
        assertTrue(cancelled)
        val cases = listOf("meiyuo", "meiyyou", "jinjnyouwi", "womingtiqnqushangbqn",
            "womngtanqushangbn", "wodenghueeginidadianha", "jjtw", "jinjtw", "womtxsb",
            "zhua", "wbmb", "zhduanyihanma", "mawanyi", "nihao", "woaini")
        for (typed in cases + cases.map(NineKeyCandidateRules::encodeDigits)) {
            val result = db.find(typed, none)
            println("$typed " + result.map { it.word to it.strong })
            if (typed.startsWith("womingtiqn") || typed.startsWith("womngtan"))
                assertEquals(phrase, result.first().word)
            assertEquals(result.size, result.distinctBy { it.word }.size)
        }
        for (code in listOf("hewei", "woqu", "woaini", "zhongguo", "shangban", "zhaobudao", "jjyw")) {
            assertTrue(code, db.find(code, none).isEmpty())
        }
        for ((code, word) in mapOf("meiyuo" to "没有", "xiaznai" to "现在",
                "wyiwei" to "我以为", "dzhaobudao" to "找不到")) {
            assertEquals(code, word, db.find(code, none).first().word)
        }
        val samples = List(120) { i ->
            val start = System.nanoTime()
            db.find(cases[i % cases.size], none)
            (System.nanoTime() - start) / 1000
        }.sorted()
        println("search microseconds p50=${samples[60]} p95=${samples[114]}")
    }
}
