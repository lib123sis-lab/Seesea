// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.junit.Assert.*
import org.junit.Test

class ProvisionalQuestionTest {
    private fun table(vararg entries: Pair<String, String>) = NineKeyFull.parse(entries.asSequence().map { (word, reading) ->
        NineKeyCandidateRules.encodeDigits(reading.replace("'", "")) + "=" + word + "|" + reading
    })

    @Test fun completeQuantityUsesOnlyAnUnambiguousReading() {
        val code = "yigebuluo"
        val reading = "yi'ge'bu'luo"
        val table = table("一个部落" to reading)
        val source = File("src/main/assets/lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val readings = CommonReadings.build(source.rows.asSequence())
        val packed = NineKeyFull.fromPacked(File("src/main/assets/lexicon/full.slx")
            .inputStream().use { PackedReadings.read(it) }, source)
        assertEquals("一个部落", readings.provisionalQuantity(code, packed))
        assertNull(readings.provisionalQuantity(code.dropLast(1), packed))
        assertNull(readings.provisionalQuantity(code, null))
        assertNull(readings.provisionalQuantity("ygbl", table))
        assertNull(readings.provisionalQuantity(code, table("一哥部落" to reading)))
        val ambiguous = CommonReadings.build(sequenceOf("一个部落\t$reading", "一哥部落\t$reading"))
        assertNull(ambiguous.provisionalQuantity(code, table))
    }

    @Test fun realCityQuestionsStaySelectableAfterRepeatedMemoryPressure() {
        val source = File("src/main/assets/lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val readings = CommonReadings.build(source.rows.asSequence())
        val table = NineKeyFull.fromPacked(File("src/main/assets/lexicon/full.slx")
            .inputStream().use { PackedReadings.read(it) }, source)
        val cases = mapOf("nizaihangzhouma" to "你在杭州吗", "niquguohangzhouma" to "你去过杭州吗",
            "ninzaishenzhenma" to "您在深圳吗", "nimenzaichangshama" to "你们在长沙吗")
        repeat(3) {
            readings.trimQueries()
            table.releaseReverseIndex()
            for ((code, expected) in cases) {
                assertEquals(code, expected, readings.provisionalQuestion(code, table) { false })
                assertEquals(code, expected, readings.lookup(code, false).withPackedWord(code, table).wholePhrase(code))
            }
            assertNull(table.readyWordLookup())
        }
        for (code in listOf("nizaihangzhou", "nizaihangzhoum", "nizaingzhouma", "nizaihangouma",
                "nizaishanghaima", "nizaiwuhanma", "nizaihangzhouma2", "niquguoma", "nizaixianma")) {
            assertNull(code, readings.provisionalQuestion(code, table) { false })
        }
        assertNull(readings.provisionalQuestion("nizaihangzhouma", table) { it == "杭州" })
        assertNull(readings.provisionalQuestion("nizaihangzhouma", null) { false })
    }

    @Test fun packedSpellingKeepsAllExactHitsAndRejectsCollidingDigits() {
        val packed = File("src/main/assets/lexicon/full.slx").inputStream().use { PackedReadings.read(it) }
        val table = NineKeyFull.fromPacked(packed, emptyMap())
        for (bucket in packed.keys.indices step 37) {
            val entries = table.exactEntries(packed.keys[bucket])
            val grouped = entries.filter { it.first.length >= 2 }.groupBy(
                { it.second.replace("'", "") }, { it.first }
            )
            for ((code, words) in grouped) {
                if (code.length !in 3..40) continue
                assertEquals(code, words.distinct().take(6), table.spelledWords(code))
                assertEquals(code, words.take(1), table.spelledWords(code, 1))
            }
        }
        assertNull(table.readyWordLookup())
    }

    @Test fun incompleteAndCompetingReadingsWaitForTheRanker() {
        val readings = CommonReadings.build(emptySequence())
        val code = "nizaihangzhouma"
        val city = "杭州" to "hang'zhou"
        val municipality = "杭州市" to "hang'zhou'shi"
        val ordinary = table(city, municipality)
        assertEquals("你在杭州吗", readings.provisionalQuestion(code, ordinary) { false })
        for (index in listOf(table(city), table(municipality), table(city, municipality, "航舟" to "hang'zhou"),
                table(city, municipality, "航周市" to "hang'zhou'shi"),
                table(city, municipality, "拟在杭州吗" to "ni'zai'hang'zhou'ma"))) {
            assertNull(readings.provisionalQuestion(code, index) { false })
        }
        for (entry in listOf("拟在杭州吗\tni'zai'hang'zhou'ma", "航舟\thang'zhou")) {
            assertNull(CommonReadings.build(sequenceOf(entry)).provisionalQuestion(code, ordinary) { false })
        }
    }
}
