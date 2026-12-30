package org.fcitx.fcitx5.android.ranking

import org.fcitx.fcitx5.android.data.ranking.RankingFeedback
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UserCandidateRankerTest {
    @Test fun backgroundReadersWaitForTheWholeUsageTableWithoutBlockingReadiness() {
        val begun = CountDownLatch(1)
        val release = CountDownLatch(1)
        val storage = object : UserCandidateRanker.Storage {
            override fun read(): String? {
                begun.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return null
            }

            override fun write(content: String) = Unit
        }
        val ranker = UserCandidateRanker(storage)
        ranker.preload()
        try {
            assertTrue(begun.await(5, TimeUnit.SECONDS))
            assertFalse(ranker.usageReady)
        } finally {
            release.countDown()
        }
        ranker.awaitUsageLoaded()
        assertTrue(ranker.usageReady)
    }


    private class MemoryStorage : UserCandidateRanker.Storage {
        var content: String? = null
        var writes = 0

        override fun read(): String? = content

        override fun write(content: String) {
            this.content = content
            writes++
        }
    }

    @Test fun explicitSelectionsShareOnlyRecalledWordsAndCountAliasesOnce() {
        val storage = MemoryStorage()
        val taps = MemoryStorage()
        val ranker = UserCandidateRanker(storage, selectionStorage = taps)
        val list = listOf("周三", "早上", "舟山")
        ranker.record("舟山", "zhoushan", Kind.AUTO_COMMIT)
        assertEquals(null, ranker.sharedMove(list))
        ranker.record("舟山", "zhoushan", Kind.SELECT, alias = "94687426")
        assertEquals(2 to 1, ranker.sharedMove(list))
        ranker.record("舟山", "97", Kind.SELECT)
        assertEquals(2 to 0, ranker.sharedMove(list))
        assertEquals(null, ranker.sharedMove(list.take(2)))
        ranker.flush()
        val restored = UserCandidateRanker(storage, selectionStorage = taps)
        restored.entries()
        assertEquals(2 to 0, restored.sharedMove(list))
        restored.record("舟山", "97", Kind.UNDO)
        assertEquals(2 to 1, restored.sharedMove(list))
    }

    @Test fun oneTapRemainsVisibleAndSecondTapLeadsAfterYears() {
        var now = 1000L
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { now })
        val list = listOf("周三", "早上", "舟山")
        ranker.record("舟山", "zs", Kind.SELECT)
        now += 3650L * 86400000
        assertEquals(2 to 1, ranker.sharedMove(list))
        ranker.record("舟山", "zs", Kind.SELECT)
        now += 3650L * 86400000
        assertEquals(2 to 0, ranker.sharedMove(list))
    }

    @Test fun automaticCommitPreservesButDoesNotDoubleTheTapAfterReload() {
        val storage = MemoryStorage()
        val taps = MemoryStorage()
        var now = 1000L
        val list = listOf("周三", "早上", "舟山")
        val ranker = UserCandidateRanker(storage, clock = { now }, selectionStorage = taps)
        ranker.record("舟山", "zs", Kind.SELECT)
        now += 31L * 86400000L
        ranker.record("舟山", "zs", Kind.AUTO_COMMIT)
        ranker.flush()
        val restored = UserCandidateRanker(storage, clock = { now }, selectionStorage = taps)
        restored.entries()
        assertEquals(2 to 1, restored.sharedMove(list))
        restored.record("舟山", "zs", Kind.SELECT)
        assertEquals(2 to 0, restored.sharedMove(list))
    }

    @Test fun undoCountsOnlyTheOriginalTapAcrossBothLayouts() {
        val ranker = UserCandidateRanker(MemoryStorage())
        val list = listOf("周三", "早上", "舟山")
        ranker.record("舟山", "zs", Kind.SELECT, alias = "97")
        repeat(3) { ranker.record("舟山", "97", Kind.SELECT, alias = "zs") }
        repeat(2) { ranker.record("舟山", "97", Kind.UNDO, alias = "zs") }
        assertEquals(2 to 0, ranker.sharedMove(list))
        ranker.record("舟山", "97", Kind.UNDO, alias = "zs")
        assertEquals(2 to 1, ranker.sharedMove(list))
    }

    @Test fun correctingOneSelectionLeavesTheEarlierExplicitChoiceAvailable() {
        val ranker = UserCandidateRanker(MemoryStorage())
        val words = listOf("新华书店", "西红柿", "小红书")
        ranker.record("小红书", "xiaohongshu", Kind.SELECT)
        ranker.record("西红柿", "xhs", Kind.SELECT)
        ranker.noteDeletedAfterCommit("西红柿", "xhs")
        assertEquals(2 to 1, ranker.sharedMove(words))
        ranker.record("小红书", "xhs", Kind.SELECT)
        assertEquals(2 to 0, ranker.sharedMove(words))
    }

    @Test fun letterSelectionsReachOnlyVerifiedNumericInitials() {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1000L })
        val ready = CountDownLatch(1)
        ranker.preloadForNineKey { ready.countDown() }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        val readings = listOf("今天吃什么" to "5468426244743663")
        ranker.record("今天吃什么", "jintianchishenme", Kind.SELECT)
        assertTrue(ranker.learnedInitials("58276", readings, emptySet()).isEmpty())
        ranker.record("今天吃什么", "jtcsm", Kind.SELECT)
        assertEquals(listOf("今天吃什么"), ranker.learnedInitials("58276", readings, emptySet()))
        assertTrue(ranker.learnedInitials("58276", readings, setOf("今天吃什么")).isEmpty())
        assertTrue(ranker.entries().none { it.code == "58276" })
    }

    @Test fun repeatedFullSpellingHelpsInitialsWithoutCreatingAnAlias() {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1000L })
        val ready = CountDownLatch(1)
        ranker.preloadForNineKey { ready.countDown() }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        val readings = listOf("舟山" to "94687426", "晚上" to "92674264")
        ranker.record("舟山", "94687426", Kind.SELECT)
        assertTrue(ranker.learnedInitials("97", readings, emptySet()).isEmpty())
        ranker.record("舟山", "94687426", Kind.SELECT)
        assertEquals(listOf("舟山"), ranker.learnedInitials("97", readings, emptySet()))
        assertTrue(ranker.learnedInitials("97", readings, setOf("舟山")).isEmpty())
        assertTrue(ranker.entries().none { it.code == "97" })
        ranker.record("舟山", "94687426", Kind.UNDO)
        assertTrue(ranker.learnedInitials("97", readings, emptySet()).isEmpty())
    }

    @Test fun unrelatedPrefixMemoryCannotConsumeTheRemainingSpelling() {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1000L })
        val ready = CountDownLatch(1)
        ranker.preloadForNineKey { ready.countDown() }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        val words = listOf("中国科学院", "中国")
        repeat(2) { ranker.record("中国", "zhongguo", Kind.SELECT) }
        assertEquals(null, ranker.sharedMove(words, "zgkxy"))
        assertEquals(1 to 0, ranker.sharedMove(listOf("中果", "中国"), "zg"))
        repeat(2) { ranker.record("中国", "zgkxy", Kind.SELECT) }
        assertEquals(1 to 0, ranker.sharedMove(words, "zgkxy"))
    }

    @Test fun latestEligibleChoiceWinsAndPrunedCandidatesKeepTheirSlots() {
        var now = 1000L
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { now++ })
        val code = "shijie"
        val words = listOf("世界", "时节", "视界", "师姐")
        for (word in words.takeLast(2)) repeat(2) { ranker.record(word, code, Kind.SELECT) }
        ranker.record("时节", code, Kind.SELECT)
        val slots = requireNotNull(ranker.selectionSlots(code))
        assertEquals(listOf("师姐", "时节", "世界"), slots.order(listOf("世界"), words))
        assertEquals("视界", ranker.selectionSlots(code) { it != "师姐" }?.first)
        assertEquals(listOf("世界"), slots.order(listOf("世界")))
    }

    @Test fun namedOperatorsLearnOnlyDirectTapsOnTheirOwnCodeAcrossReloads() {
        val usage = MemoryStorage()
        val taps = MemoryStorage()
        fun fresh() = UserCandidateRanker(usage, selectionStorage = taps)
        val ranker = fresh()
        val words = listOf("大于号", "大于", ">")
        ranker.record(">", "dayuhao", Kind.AUTO_COMMIT)
        assertEquals(null, ranker.selectionSlots("dayuhao"))
        ranker.record(">", "dayuhao", Kind.SELECT, alias = "3298426")
        assertEquals(null, ranker.selectionSlots("3298426"))
        ranker.record(">", "3298426", Kind.SELECT)
        for (code in listOf("dayuhao", "3298426")) {
            assertEquals(">", ranker.selectionSlots(code)?.visible)
            ranker.record(">", code, Kind.SELECT)
            assertEquals(">", ranker.selectionSlots(code)?.order(words)?.first())
            assertEquals(null, ranker.selectionSlots(code) { it != ">" })
        }
        assertEquals(null, ranker.sharedMove(words, "dayu"))
        ranker.flush()
        val restored = fresh()
        restored.awaitUsageLoaded()
        assertEquals(null, restored.sharedMove(words, "dayu"))
        for (code in listOf("dayuhao", "3298426")) {
            assertEquals(">", restored.selectionSlots(code)?.first)
            restored.record(">", code, Kind.UNDO)
            assertEquals(">", restored.selectionSlots(code)?.visible)
        }
    }

    @Test fun restoredOperatorsRemainLocalToTheSelectedSpelling() {
        val source = UserCandidateRanker(MemoryStorage())
        repeat(2) { source.record("=", "denghao", Kind.SELECT) }
        val backup = source.backupSnapshot()
        val restored = UserCandidateRanker(MemoryStorage())
        restored.merge(backup.entries)
        restored.mergeFeedback(RankingFeedback.parse(backup.entries, backup.selections, backup.skips))
        assertEquals("=", restored.selectionSlots("denghao")?.first)
        assertEquals(null, restored.selectionSlots("dengyuhao"))
        assertEquals(null, restored.sharedMove(listOf("等于号", "等于", "="), "dengyuhao"))
    }

    @Test fun operatorsRequireMatchingNamesAndNeverJoinWithTheNextWord() {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1000L })
        for ((code, word) in listOf("dayu" to ">", "dayuhao" to "<", "329842" to ">",
                "3298426" to "=", "jiahao" to "!", "genhao" to "x")) {
            repeat(2) { ranker.record(word, code, Kind.SELECT) }
            assertEquals(null, ranker.selectionSlots(code))
        }
        ranker.record("√", "genhao", Kind.SELECT)
        ranker.record("好", "hao", Kind.SELECT)
        assertEquals("√", ranker.selectionSlots("genhao")?.visible)
        assertFalse(ranker.wordsForCode("genhao").contains("√好"))
    }

    @Test fun directSelectionsReserveVisibleThenFirstEvenAfterRankingAndDecay() {
        for (code in listOf("gaishurufa", "4247487832")) {
            var now = 1000L
            val ranker = UserCandidateRanker(MemoryStorage(), clock = { now })
            val words = listOf("该输入法", "概述", "该", "改输入法")
            val chosen = words.last()
            fun order() = ranker.selectionSlots(code)?.order(words) ?: words
            ranker.record(chosen, code, Kind.AUTO_COMMIT)
            assertEquals(words, order())
            ranker.record(chosen, code, Kind.SELECT, "alias")
            assertEquals(chosen, order()[1])
            assertEquals(null, ranker.selectionSlots("alias"))
            assertEquals(null, ranker.selectionSlots(code.dropLast(1)))
            now += 60000L
            ranker.record(chosen, code, Kind.SELECT)
            repeat(3) { ranker.noteIgnored(chosen, code) }
            assertEquals(chosen, order().first())
            ranker.record(chosen, code, Kind.UNDO)
            assertEquals(chosen, order()[1])
            ranker.record(chosen, code, Kind.FORGET)
            assertEquals(words, order())
        }
    }

    @Test fun alphabeticPreferenceNeedsTwoDirectChoicesAndReactsToCorrection() {
        var now = 1000L
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { now })
        val words = listOf("本书如法", "本输入法")
        val code = "benshurufa"
        fun winner() = ranker.confirmedSpelling(code, words)
        ranker.record(words.first(), code, Kind.SELECT)
        repeat(5) { ranker.record(words.first(), code, Kind.AUTO_COMMIT) }
        assertEquals(null, winner())
        ranker.record(words.first(), code, Kind.SELECT)
        assertEquals(words.first(), winner())
        ranker.record(words.first(), code, Kind.UNDO)
        assertEquals(null, winner())
        repeat(2) { now += 60000L; ranker.record(words.last(), code, Kind.SELECT) }
        assertEquals(words.last(), winner())
        assertEquals(null, ranker.confirmedSpelling("benshuru", words))
    }

    @Test fun repeatedWinnerComparesTheWholeCodeBucket() {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1000L })
        val ready = CountDownLatch(1)
        ranker.preloadForNineKey { ready.countDown() }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        val words = listOf("尼号", "你好")
        ranker.record("尼号", "64426", Kind.SELECT)
        assertEquals(null, ranker.repeatedSelection("64426", words))
        repeat(7) { ranker.record("尼号", "64426", Kind.SELECT) }
        repeat(17) { ranker.record("你好", "64426", Kind.SELECT) }
        assertEquals("你好", ranker.repeatedSelection("64426", words))
        assertEquals("尼号", ranker.repeatedSelection("64426", listOf("尼号")))
        assertEquals(null, ranker.repeatedSelection("6442", words))
    }

    private fun entriesOf(storage: MemoryStorage): List<List<String>> =
        storage.content.orEmpty()
            .lineSequence()
            .filter { it.isNotBlank() }
            .map { it.split('\t') }
            .toList()

    @Test
    fun storageRoundTripKeepsRows() {
        val storage = MemoryStorage()
        var now = 1_000L
        val first = UserCandidateRanker(storage, clock = { now })
        first.record("你", "ni", Kind.SELECT)
        first.flush()

        assertEquals(1, entriesOf(storage).size)
        assertEquals(listOf("ni", "你", "1.0", "1000"), entriesOf(storage)[0])

        val second = UserCandidateRanker(storage, clock = { now })
        assertEquals(1, second.entries().size)
        assertEquals("你", second.entries()[0].word)
        assertEquals(1.0, second.entries()[0].count, 0.0)
        assertEquals("ni", second.entries()[0].code)
    }

    @Test
    fun singleSelectionIsCappedAtZeroPointSix() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你", "ni", Kind.SELECT)
        assertEquals(0.6, ranker.boost("你", "ni", 1_000L), 1e-9)
        // A different word under the same code is not boosted by someone else's history.
        assertEquals(0.0, ranker.boost("他", "ni", 1_000L), 1e-9)
    }

    @Test
    fun threeSelectionsOutrankASingleSelection() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        repeat(3) { ranker.record("你", "ni", Kind.SELECT) }
        ranker.record("他", "ni", Kind.SELECT)

        val boosted = ranker.boost("你", "ni", 1_000L)
        val single = ranker.boost("他", "ni", 1_000L)
        assertEquals(UserCandidateRanker.MAX_BOOST, boosted, 1e-9)
        assertEquals(0.6, single, 1e-9)

        // The three-times-selected candidate can move into the top three even from the tail.
        val reordered = ranker.reorder(listOf("他", "们", "好", "你"), "ni")
        assertEquals(listOf("你", "他", "们", "好"), reordered)
    }

    @Test
    fun frequencySurvivesYearsWithoutUse() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 0L })
        repeat(4) { ranker.record("你", "ni", Kind.SELECT) }

        assertEquals(2.0, ranker.boost("你", "ni", 0L), 1e-9)

        val thirtyDays = 30L * 24L * 60L * 60L * 1000L
        assertEquals(2.0, ranker.boost("你", "ni", thirtyDays * 120), 1e-9)
    }

    @Test
    fun forgetHalvesTheCountAndKeepsAFloor() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 5_000L })
        repeat(4) { ranker.record("你", "ni", Kind.SELECT) }
        ranker.record("你", "ni", Kind.FORGET)
        assertEquals(2.0, ranker.entries().single().count, 1e-9)
        assertTrue(ranker.boost("你", "ni", 5_000L) < UserCandidateRanker.MAX_BOOST)

        repeat(8) { ranker.record("你", "ni", Kind.FORGET) }
        assertEquals(0.05, ranker.entries().single().count, 1e-9)
        assertTrue(ranker.boost("你", "ni", 5_000L) > 0.0)
    }

    @Test
    fun undoRemovesAJustRecordedSelection() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你", "ni", Kind.SELECT)
        ranker.record("你", "ni", Kind.UNDO)
        assertTrue(ranker.entries().isEmpty())
        assertEquals(0.0, ranker.boost("你", "ni", 1_000L), 1e-9)
    }

    @Test
    fun autoCommitCountsLessThanAnExplicitSelection() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你", "ni", Kind.AUTO_COMMIT)
        assertEquals(0.5, ranker.entries().single().count, 1e-9)
    }

    @Test
    fun lruEvictsTheLeastRecentlyUsedRow() {
        val storage = MemoryStorage()
        var now = 0L
        val ranker = UserCandidateRanker(storage, clock = { now }, maxRows = 3)
        for (word in listOf("一", "二", "三", "四")) {
            now += 100L
            ranker.record(word, "ni", Kind.SELECT)
        }
        ranker.flush()

        assertEquals(3, ranker.entries().size)
        val words = ranker.entries().map { it.word }.toSet()
        assertEquals(setOf("二", "三", "四"), words)
        assertFalse(storage.content.orEmpty().contains("一"))
    }

    @Test
    fun prefixFamilyBoostAppliesToRelatedCodes() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        repeat(4) { ranker.record("你", "nihao", Kind.SELECT) }

        assertEquals(2.0, ranker.boost("你", "ni", 1_000L), 1e-9)
        assertEquals(2.0, ranker.boost("你", "n", 1_000L), 1e-9)
        assertEquals(0.0, ranker.boost("你", "hao", 1_000L), 1e-9)
        assertEquals(0.0, ranker.boost("他", "ni", 1_000L), 1e-9)
    }

    @Test
    fun reorderIsStableWithoutBaseScores() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("你", "ni", Kind.SELECT)
        ranker.record("他", "ni", Kind.SELECT)

        // Same boost tier: original order must be preserved.
        assertEquals(
            listOf("他", "你", "们"),
            ranker.reorder(listOf("他", "你", "们"), "ni")
        )
        // No history at all: untouched.
        assertEquals(
            listOf("甲", "乙", "丙"),
            ranker.reorder(listOf("甲", "乙", "丙"), "ta")
        )
        // Blank code: untouched.
        assertEquals(listOf("甲", "乙"), ranker.reorder(listOf("甲", "乙"), "  "))
    }

    @Test
    fun reorderWithBaseScoresAddsTheBoost() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("乙", "ni", Kind.SELECT)

        val reordered = ranker.reorder(
            candidates = listOf("甲", "乙", "丙"),
            code = "ni",
            baseScores = listOf(1.0, 0.9, 0.8)
        )
        assertEquals(listOf("乙", "甲", "丙"), reordered)
    }

    @Test
    fun malformedLinesAreSkippedAndRewritten() {
        val storage = MemoryStorage()
        storage.content = buildString {
            append("ni\t你\t2\t1000\n")
            append("garbage\n")
            append("ni\t好\tNaN\t1000\n")
            append("ni\t坏\t1\t-5\n")
            append("ni\t你\t1\t500\n")
            append("\t\t\t\n")
        }
        val ranker = UserCandidateRanker(storage, clock = { 2_000L })

        assertEquals(1, ranker.entries().size)
        assertEquals(3.0, ranker.entries().single().count, 1e-9)
        assertEquals(1_000L, ranker.entries().single().lastUsedMs)
        assertEquals(UserCandidateRanker.MAX_BOOST, ranker.boost("你", "ni", 2_000L), 1e-9)

        ranker.record("们", "ni", Kind.SELECT)
        ranker.flush()
        val rows = entriesOf(storage)
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.size == 4 })
        assertFalse(storage.content.orEmpty().contains("garbage"))
        assertFalse(storage.content.orEmpty().contains("NaN"))
    }

    @Test
    fun codeOfNormalizesWhitespaceAndCase() {
        val ranker = UserCandidateRanker(MemoryStorage())
        assertEquals("ni", ranker.codeOf("  Ni "))
        assertEquals("", ranker.codeOf(null))
        assertEquals("", ranker.codeOf("   "))
    }

    @Test
    fun fileStorageReplacesAtomically() {
        val dir = Files.createTempDirectory("user-candidate-ranking").toFile()
        try {
            val file = dir.resolve("user-ranking/usage.tsv")
            val storage = UserCandidateRanker.FileStorage(file)
            val ranker = UserCandidateRanker(storage, clock = { 1_000L })
            ranker.record("你", "ni", Kind.SELECT)
            ranker.flush()

            assertTrue(file.isFile)
            assertFalse(dir.resolve("user-ranking/usage.tsv.tmp").exists())
            val reloaded = UserCandidateRanker(UserCandidateRanker.FileStorage(file))
            assertEquals(1, reloaded.entries().size)
            assertEquals("你", reloaded.entries().single().word)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun recordAsyncQueuesLazyLoadOffCallerThread() {
        val gate = CountDownLatch(1)
        val storage = object : UserCandidateRanker.Storage {
            override fun read(): String? {
                gate.await(2, TimeUnit.SECONDS)
                return null
            }

            override fun write(content: String) = Unit
        }
        val ranker = UserCandidateRanker(storage)
        val start = System.nanoTime()
        ranker.recordAsync("你", "ni", Kind.SELECT)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertTrue("recordAsync blocked for ${elapsedMs}ms on the lazy load", elapsedMs < 250)
        gate.countDown()
        ranker.flush()
        assertEquals(1, ranker.entries().size)
        assertEquals("你", ranker.entries().single().word)
    }

    /** B3: a word learned as `xs` must be visible when the nine-key pool queries `97`. */
    @Test
    fun aliasRecordJoinsTwentySixAndNineKeyPools() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 1_000L })
        ranker.record("笑", "xs", Kind.SELECT, alias = "97")
        assertEquals(0.6, ranker.boost("笑", "97", 1_000L), 1e-9)

        ranker.record("你", "97", Kind.SELECT, alias = "ni")
        assertEquals(0.6, ranker.boost("你", "ni", 1_000L), 1e-9)
    }

    /** B4: three consecutive passes over a visible word halve it once; selecting it resets. */
    @Test
    fun threePassesHalveWeightAndSelectionResets() {
        val ranker = UserCandidateRanker(MemoryStorage(), clock = { 1_000L })
        ranker.record("笑", "xs", Kind.SELECT)
        assertEquals(1.0, ranker.entries().single().count, 1e-9)

        ranker.noteIgnored("笑", "xs")
        ranker.noteIgnored("笑", "xs")
        assertEquals(1.0, ranker.entries().single().count, 1e-9)

        ranker.noteIgnored("笑", "xs")
        assertEquals(0.5, ranker.entries().single().count, 1e-9)

        ranker.noteSelected("笑", "xs")
        ranker.noteIgnored("笑", "xs")
        ranker.noteIgnored("笑", "xs")
        assertEquals(0.5, ranker.entries().single().count, 1e-9)
    }

    @Test
    fun wholeRunWordsAreFoundByCodeMostUsedFirst() {
        val storage = MemoryStorage()
        val ranker = UserCandidateRanker(storage, clock = { 5_000L })
        ranker.record("不想理解", "buxianglijie", Kind.SELECT)
        ranker.record("不想理解", "buxianglijie", Kind.SELECT)
        ranker.record("不像里街", "buxianglijie", Kind.SELECT)
        ranker.flush()

        assertEquals(
            listOf("不想理解", "不像里街"),
            ranker.wordsForCode("buxianglijie"),
        )
        // 大小写不敏感：内部按 codeOf 归一化。
        assertEquals(listOf("不想理解"), ranker.wordsForCode("Buxianglijie", limit = 1))
        assertTrue(ranker.wordsForCode("unknown").isEmpty())
        assertTrue(ranker.wordsForCode("").isEmpty())
    }

}
