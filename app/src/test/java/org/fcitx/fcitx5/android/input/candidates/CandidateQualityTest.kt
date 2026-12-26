// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class CandidateQualityTest {
    @Test fun noStemDoesNotBringBackUnsupportedJoins() {
        val words = arrayOf("夜生活", "腋生或", "也生活")
        fun shown(saved: Int) = BackupPriority.compoundSlots("yeshenghuo", words,
            listOf(words.first()), { it == saved }, { null }, { false })
        assertEquals(listOf(0), shown(-1))
        assertEquals(listOf(0, 2), shown(2))
        assertEquals(listOf("夜生活", "腋生或", "也生活"), words.toList())
    }

    @Test fun repairedOnsetAndFullReadingsDoNotAdmitUnrelatedJoins() {
        assertEquals(listOf(0, 3, 4), BackupPriority.compoundSlots("izdong",
            arrayOf("自动", "哦自动", "欧洲", "哦主动", "自"), emptyList(),
            { it == 3 }, { null }, { true }, repairedInitial = true))
        assertEquals(listOf(0, 1, 2), BackupPriority.compoundSlots("suojian",
            arrayOf("所见", "缩减", "所建", "国际版"), listOf("所见"),
            { false }, { if (it == "国际版") "guo'ji'ban" else "suo jian" }, { true }))
        assertEquals(listOf(0, 1), BackupPriority.compoundSlots("zhetiao",
            arrayOf("这条", "这", "着", "枝条"), listOf("这条"),
            { false }, { if (it == "枝条") "zhi'tiao" else null }, { true }))
    }

    @Test fun stemUsesLongestLiveNonHiddenTicket() {
        val items = arrayOf("陈醋包", "陈", "陈醋", "陈醋", "盛出")
        val ids = intArrayOf(0, 5, -10, 8, 12)
        assertEquals(3, BackupPriority.stemTicket("陈醋包", items, ids) { false })
        assertEquals(1, BackupPriority.stemTicket("陈醋包", items, ids) { it == "陈醋" })
        assertNull(BackupPriority.stemTicket("陈醋包", items, ids) { true })
        assertNull(BackupPriority.stemTicket("陈醋包", items, intArrayOf(5)) { false })
    }

    @Test fun preservePinnedBackupAndMoveOnlyTheUnverifiedJoin() {
        val words = arrayOf("手势舞", "收拾屋", "手势", "手")
        fun slots(pin: Boolean) = BackupPriority.compoundSlots("shoushiwu", words, listOf(words[0]),
            { pin && it == 1 }, { null }, { false })
        assertEquals(listOf(0, 2, 3), slots(false))
        assertNull(slots(true))
    }

    @Test fun deferUnrelatedThirdOnlyAfterConfirmedCompoundAndStem() {
        fun weak(code: String, head: String, stem: String, last: String, reading: String, known: Boolean = false) =
            BackupPriority.compoundSlots(code, arrayOf(head, stem, last), listOf(head),
                { false }, { reading }, { known }) == listOf(0, 1)
        assertTrue(weak("chencubao", "陈醋包", "陈醋", "盛出", "sheng'chu"))
        assertTrue(weak("shoushiwu", "手势舞", "手势", "收拾屋", "shoushiwu"))
        assertFalse(weak("shoushiwu", "手势舞", "手势", "收拾", "shou'shi"))
        assertFalse(weak("shoushiwu", "手势舞", "手势", "收拾屋", "shoushiwu", true))
        assertFalse(weak("baicubao", "白醋包", "白醋", "白", "bai"))
    }

    @Test fun keepClassifierAndDelayTruncatedNoun() {
        val words = arrayOf("一个部落", "一个", "一个部", "一")
        val ids = intArrayOf(-12, 2, 1, 5)
        org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation.preferUsableBackups(
            words, ids, listOf(words.first()), -110..-100, { false }, { false })
        assertEquals(listOf("一个部落", "一个", "一", "一个部"), words.toList())
        assertEquals(listOf(-12, 2, 5, 1), ids.toList())
    }

    @Test fun exactCompoundBeatsUnverifiedSplitWithMatchingPrefix() {
        val words = arrayOf("白粗暴", "白醋报", "白醋包", "白醋", "白")
        fun prefer(known: Boolean, rows: Array<String> = words) =
            ExactPhrasePromotion.preferCompound(rows[0], "白醋包", rows, listOf("白醋包")) { known }
        assertTrue(prefer(false))
        assertFalse(prefer(true))
        assertFalse(prefer(false, arrayOf("白粗暴", "白醋包", "白")))
        val (ranked, tickets) = ExactPhrasePromotion.promote(words, intArrayOf(0, 1, 2, 3, 4), "白醋包")
        org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation.preferUsableBackups(
            ranked, tickets, listOf("白醋包"), -110..-100, { false }, { false })
        assertEquals(listOf("白醋包", "白醋", "白"), ranked.take(3))
        assertEquals(listOf(2, 3, 4, 0, 1), tickets.toList())
    }

    private fun order(words: List<String>, made: Set<Int>, protected: Set<Int> = emptySet(),
                      known: Set<String> = emptySet()) = CandidateQuality.order(words,
        listOf("沃集鲜", "安吉县"), { it in made }, { it !in made }, { it in protected }, { it in known })
        ?.toList() ?: words.indices.toList()

    @Test fun shippedDictionaryCanComposeAConflictingSplit() {
        val packed = java.io.File("src/main/assets/lexicon/full.slx").inputStream().use { PackedReadings.read(it) }
        val table = NineKeyFull.fromPacked(packed, emptyMap())
        val assembled = mutableListOf<String>()
        org.fcitx.fcitx5.android.input.candidates.sentence.SentenceWordSources.extraWords(
            syllables = listOf("wo", "ji", "xi", "an"), tableEntries = table::exactEntries,
            collectCombination = { assembled.add(it) })
        assertTrue("我既西安" in assembled)
        val exact = table.spelledWords("wojixian", 32)
        assertTrue("沃集鲜" in exact)
        val words = listOf("沃集鲜") + assembled + "沃"
        val ids = CandidateQuality.order(words, exact, { it in 1..assembled.size },
            { it == words.lastIndex }, { false }, { false })!!
        assertFalse("我既西安" in ids.map(words::get))
        assertEquals(listOf("沃集鲜", "沃"), ids.take(2).map(words::get))
    }

    @Test fun preferEverydayEndingsAndRetainSupportedJoins() {
        val pairs = listOf("我既煤油", "我既美油", "我既没有", "我急没有")
        assertEquals(listOf("我既没有"), CandidateQuality.joins(pairs, emptyList(), listOf("没有")) { false })
        assertEquals(listOf("我在西安"), CandidateQuality.joins(listOf("我在西岸", "我在西安"),
            emptyList(), listOf("西安")) { false })
        assertEquals(listOf("行吧行吧"), CandidateQuality.joins(listOf("我既西安", "行吧行吧"),
            listOf("沃集鲜"), listOf("西安")) { it == "行吧行吧" })
        assertSame(pairs, CandidateQuality.joins(pairs, emptyList(), emptyList()))
    }

    @Test fun usefulBackupsRetainNativeTickets() {
        val words = arrayOf("沃集鲜", "我极限", "我吉祥", "我", "沃", "卧")
        val ids = intArrayOf(-10, 0, 1, 7, 12, 23)
        org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation.preferUsableBackups(
            words, ids, listOf("沃集鲜"), -110..-100, { false }, { it == "我" })
        assertEquals(listOf("沃集鲜", "我", "沃"), words.take(3))
        assertEquals(listOf(-10, 7, 12, 0, 1, 23), ids.toList())
    }

    @Test fun correctedHeadDoesNotExemptLowerTickets() {
        val words = listOf("沃集鲜", "我及", "我既西安", "我急西岸", "我", "沃")
        assertEquals(listOf(0, 4, 5, 1, 3), order(words, setOf(2, 3)))
        assertEquals(listOf(0, 1, 2, 4, 5, 3), order(words, setOf(2, 3), setOf(1, 2)))
    }

    @Test fun protectedAndNativeTicketsStaySelectable() {
        val words = listOf("沃集鲜", "我既西安", "沃", "安吉县")
        assertEquals(listOf(0, 2, 3, 1), order(words, emptySet()))
        assertEquals(words.indices.toList(), order(words, setOf(1), setOf(1)))
        assertEquals(words.indices.toList(), order(words, setOf(1), known = setOf("我既西安")))
    }

    @Test fun digitCollisionsAndPrefixesSurvive() {
        val words = listOf("沃集鲜", "我既西安", "安吉县", "沃", "沃集")
        assertEquals(listOf(0, 2, 3, 4), order(words, setOf(1, 2)))
    }

    @Test fun noExactLeaderNoPruning() {
        for (head in listOf("我在西安", "我既没有", "我既然", "行吧行吧")) {
            val words = listOf(head, "我既西安", "我")
            assertEquals(words.indices.toList(), order(words, setOf(1)))
        }
        assertTrue(CandidateQuality.supported("行吧行吧"))
    }

    @Test fun preservesAllPositionsBeyondTheWindow() {
        val words = listOf("沃集鲜", "我及") + List(30) { "沃" } + "我既西安"
        val ids = order(words, setOf(words.lastIndex))
        assertEquals(words.indices.toList(), ids.sorted())
        assertEquals(words.lastIndex, ids.last())
    }
}
