/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * G24: how the personal dictionary page merges the curated [UserDictStore] with the learned
 * [UserCandidateRanker] rows, and how edits are mirrored back into the ranker.
 */
class PersonalDictionaryRepositoryTest {

    private class MemoryStorage : UserCandidateRanker.Storage {
        var payload: String? = null
        var writes = 0

        override fun read(): String? = payload

        override fun write(content: String) {
            payload = content
            writes++
        }
    }

    private class DictStorage : UserDictStorage {
        var payload: String? = null

        override fun read(): String? = payload

        override fun write(payload: String) {
            this.payload = payload
        }
    }

    private val now = 1_700_000_000_000L

    private lateinit var dictStorage: DictStorage
    private lateinit var rankerStorage: MemoryStorage
    private lateinit var store: UserDictStore
    private lateinit var ranker: UserCandidateRanker
    private lateinit var repository: PersonalDictionaryRepository

    @Before
    fun setUp() {
        dictStorage = DictStorage()
        store = UserDictStore(dictStorage)
        rankerStorage = MemoryStorage()
        ranker = UserCandidateRanker(rankerStorage, clock = { now })
        repository = PersonalDictionaryRepository(store, ranker, clock = { now })
        ranker.replaceAll(
            listOf(
                UserCandidateRanker.Entry("nihao", "你好", 3.0, now),
                UserCandidateRanker.Entry("shijie", "世界", 7.5, now),
            )
        )
    }

    @Test fun personalPageExcludesLearningAndClearsOnlyManualEntries() {
        assertTrue(repository.personalRows().isEmpty())
        assertTrue(repository.add("新词", "xinci", 45).isSuccess)
        assertEquals(listOf("新词"), repository.personalRows().map { it.word })
        repository.clearPersonalRows()
        assertTrue(repository.personalRows().isEmpty())
        assertEquals(setOf("你好", "世界"), ranker.entries().map { it.word }.toSet())
    }

    private fun rankerWord(word: String) =
        ranker.entries().firstOrNull { it.word == word }

    @Test
    fun rows_mergeCuratedAndLearnedWithoutDuplicates() {
        assertTrue(repository.add("你好", "nihao", 40).isSuccess)

        val rows = repository.rows()

        assertEquals(listOf("你好", "世界"), rows.map { it.word })
        assertEquals(40, rows[0].weight)
        assertFalse(rows[0].learned)
        assertEquals("世界", rows[1].word)
        assertTrue(rows[1].learned)
        assertEquals(7.5, rows[1].count, 0.0001)
    }

    @Test
    fun add_mirrorsWeightIntoRankerAsCount() {
        assertTrue(repository.add("你好", "nihao", 50).isSuccess)

        val learned = rankerWord("你好")

        assertNotNull(learned)
        assertEquals(5.0, learned!!.count, 0.0001)
        assertEquals("nihao", learned.code)
    }

    @Test
    fun addingASecondCodeKeepsTheLearnedCodeAndBothCuratedCodes() {
        ranker.merge(listOf(UserCandidateRanker.Entry("nh", "你好", 8.0, now)))
        repository.add("你好", "Nihao", 40).getOrThrow()
        repository.add("你好", "nihaob", 70).getOrThrow()

        val rows = repository.rows().filter { it.word == "你好" }
        assertEquals(listOf("nihaob", "nihao", "nh"), rows.map { it.code })
        assertEquals(listOf(false, false, true), rows.map { it.learned })
        assertEquals(
            mapOf("nihao" to 4.0, "nihaob" to 7.0, "nh" to 8.0),
            ranker.entries().filter { it.word == "你好" }.associate { it.code to it.count },
        )
    }

    @Test
    fun editingAndDeletingASelectedPronunciationKeepsOtherRowsAndCounts() {
        ranker.merge(listOf(UserCandidateRanker.Entry("nh", "你好", 8.0, now)))
        repository.add("你好", "nihao", 40).getOrThrow()
        repository.add("你好", "nihaob", 70).getOrThrow()
        val row = repository.rows().single { it.word == "你好" && it.code == "nihaob" }

        assertEquals(22, repository.updateWeight(row, 22).getOrThrow().weight)
        assertEquals(40, store.find("你好", "nihao")?.weight)
        assertEquals(2.2, ranker.entries().single { it.code == "nihaob" }.count, 0.0001)
        assertTrue(repository.remove(row))

        assertEquals(listOf("nihao", "nh"), repository.rows().filter { it.word == "你好" }.map { it.code })
        assertEquals(8.0, ranker.entries().single { it.code == "nh" }.count, 0.0001)
        assertFalse(repository.remove(row))
        assertTrue(repository.updateWeight(row, 60).isFailure)
    }

    @Test
    fun add_duplicateIsRejectedWithoutWritingRanker() {
        assertTrue(repository.add("你好", "nihao", 10).isSuccess)
        val writesAfterFirstAdd = rankerStorage.writes

        val duplicate = repository.add("你好", "nihao", 20)

        assertTrue(duplicate.isFailure)
        assertEquals(
            UserDictValidationError.DuplicateEntry("你好", "nihao"),
            (duplicate.exceptionOrNull() as UserDictValidationException).error,
        )
        assertEquals(writesAfterFirstAdd, rankerStorage.writes)
    }

    @Test
    fun add_withoutCodeKeepsCuratedRowPageOnly() {
        assertTrue(repository.add("无码词", "", 30).isSuccess)

        assertEquals(null, rankerWord("无码词"))
        val row = repository.rows().first { it.word == "无码词" }
        assertEquals(30, row.weight)
        assertEquals("", row.code)
    }

    @Test
    fun add_invalidWordIsRejectedAndLeavesBothStoresEmpty() {
        val result = repository.add("bad!")

        assertEquals(UserDictError.ILLEGAL_WORD, (result.exceptionOrNull() as UserDictException).error)
        assertTrue(store.isEmpty())
        assertEquals(2, ranker.entries().size)
    }

    @Test
    fun updateWeight_promotesLearnedWordToCuratedEntry() {
        val result = repository.updateWeight("你好", 42)

        assertTrue(result.isSuccess)
        val curated = store.find("你好")
        assertNotNull(curated)
        assertEquals(42, curated!!.weight)
        assertEquals("nihao", curated.code)

        val row = repository.rows().first { it.word == "你好" }
        assertFalse(row.learned)
        assertEquals(42, row.weight)
        assertEquals(4.2, rankerWord("你好")!!.count, 0.0001)
    }

    @Test
    fun updateWeight_rejectsUnknownAndInvalidWeight() {
        assertEquals(
            UserDictError.WEIGHT_OUT_OF_RANGE,
            (repository.updateWeight("你好", 0).exceptionOrNull() as UserDictException).error
        )
        assertTrue(store.isEmpty())
        assertEquals(3.0, rankerWord("你好")!!.count, 0.0001)
    }

    @Test
    fun remove_dropsLearnedRowFromRanker() {
        assertTrue(repository.remove("世界"))

        assertEquals(null, rankerWord("世界"))
        assertFalse(repository.rows().any { it.word == "世界" })
        assertFalse(repository.remove("世界"))
    }

    @Test
    fun clear_wipesCuratedAndLearnedEntries() {
        assertTrue(repository.add("你好", "nihao", 10).isSuccess)

        repository.clear()

        assertTrue(store.isEmpty())
        assertTrue(ranker.entries().isEmpty())
        assertTrue(repository.rows().isEmpty())
    }

    @Test
    fun rows_sortedByWeightDescendingAcrossBothHalves() {
        assertTrue(repository.add("低", "", 1).isSuccess)
        assertTrue(repository.add("高", "", 99).isSuccess)

        val rows = repository.rows()

        assertEquals(listOf("高", "世界", "你好", "低"), rows.map { it.word })
        assertEquals(listOf(99, 7, 3, 1), rows.map { it.weight })
    }

    @Test
    fun weightConversionIsClampedOnBothEnds() {
        assertEquals(1.0, PersonalDictionaryRepository.countOf(10), 0.0001)
        assertEquals(1, PersonalDictionaryRepository.weightOf(0.2))
        assertEquals(99, PersonalDictionaryRepository.weightOf(250.0))
    }

    @Test
    fun clearingStoreKeepsRankerWhenNoCuratedEntryHasCode() {
        assertTrue(repository.add("无码", "", 10).isSuccess)

        repository.clear()

        assertTrue(store.isEmpty())
    }

    @Test fun batchRemovalPreservesManualPairsAndOtherImportsAfterRestart() {
        val manual = UserDictEntry("行", "hang", position = 1)
        repository.add(manual.word, manual.code, position = 1).getOrThrow()
        val shared = UserDictEntry("南看海", "nkh", position = 3)
        val a = repository.importEntries(listOf(manual, shared, UserDictEntry("行", "xing")), "a.tsv")
        assertEquals(2, a.imported.size)
        repository.importEntries(listOf(shared, UserDictEntry("西湖", "xh")), "b.tsv")
        val restart = PersonalDictionaryRepository(UserDictStore(dictStorage), ranker)
        val batches = restart.importBatches()
        assertEquals(listOf("b.tsv", "a.tsv"), batches.map { it.name })
        assertEquals(listOf(2, 2), batches.map { it.count })
        assertEquals(1, restart.removeBatch(batches.last().id))
        assertEquals(0, restart.removeBatch(batches.last().id))
        assertEquals(3, restart.personalRows().single { it.code == "nkh" }.position)
        assertEquals(setOf("hang", "nkh", "xh"), ranker.entries().map { it.code }.toSet() - setOf("nihao", "shijie"))
        assertEquals(2, restart.removeBatch(batches.first().id))
        assertEquals(listOf(manual), UserDictStore(dictStorage).entries())
    }

    @Test fun editingOrExplicitlyAddingAnImportPromotesItToManualOwnership() {
        repository.importEntries(listOf(UserDictEntry("城市", "cs"), UserDictEntry("茶", "cha"),
            UserDictEntry("西湖", "xh")), "places")
        val id = repository.importBatches().single().id
        val city = repository.personalRows().single { it.code == "cs" }
        assertEquals(id, city.batchId)
        repository.editPair(city, city.word, city.code, city.weight, position = 99)
        repository.add("茶", "cha", position = 2).getOrThrow()
        assertEquals(1, repository.removeBatch(id))
        assertEquals(setOf(2, 99), repository.personalRows().map { it.position }.toSet())
        assertTrue(repository.personalRows().all { it.batchId == null })
    }

    @Test fun codedPhrasesAndPositionsAreValidatedAndSurviveReload() {
        val body = "会议地址：西湖区 2 号，下午 3:00 集合。".repeat(4)
        repository.add(body, "dz", position = 2).getOrThrow()
        assertEquals(2, UserDictStore(dictStorage).find(body, "dz")?.position)
        assertTrue(repository.add("无编码", position = 1).isFailure)
        assertTrue(repository.add("错位", "cw", position = 0).isFailure)
        assertTrue(repository.add("错位", "cw", position = 100).isFailure)
        assertTrue(repository.add("换\n行", "hh").isFailure)
        assertTrue(repository.add("字".repeat(513), "z").isFailure)
    }

    @Test fun versionOneEntriesStayManualAndNaturallyRanked() {
        dictStorage.payload = """{"version":1,"entries":[{"word":"原词","code":"yc","weight":50}]}"""
        repository.importEntries(listOf(UserDictEntry("原词", "yc"), UserDictEntry("另一词", "lyc")), "demo")
        assertEquals(1, repository.removeBatch(repository.importBatches().single().id))
        assertEquals(listOf(UserDictEntry("原词", "yc", 50)), UserDictStore(dictStorage).entries())
    }
}
