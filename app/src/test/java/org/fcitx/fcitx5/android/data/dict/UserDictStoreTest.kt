/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G24: validation, ordering and persistence of the user-curated personal dictionary.
 *
 * Uses an in-memory [UserDictStorage] so the rules are tested without Android.
 */
class UserDictStoreTest {
    @Test fun conflictsAdvanceWithinOneReadingAndPersist() {
        val storage = MemoryStorage()
        val store = UserDictStore(storage)
        store.add("行", "xing", position = 1).getOrThrow()
        store.add("型", "xing", position = 2).getOrThrow()
        assertEquals(3, store.add("形", "XING", position = 1).getOrThrow().position)
        store.replacePair(UserDictKey("型", "xing"), false, "型", "xing", 10, position = 1)
        assertEquals(2, store.find("型", "xing")?.position)
        val accepted = store.importEntries(listOf(
            UserDictEntry("星", "xing", position = 2),
            UserDictEntry("行", "hang", position = 1),
            UserDictEntry("行", "xing"),
            UserDictEntry("醒", "xing", position = 1)
        ))
        assertEquals(listOf(4, 1, 5), accepted.imported.map { it.position })
        val loaded = UserDictStore(storage)
        assertEquals(4, loaded.find("星", "xing")?.position)
        loaded.removeBatch(loaded.importBatches().single().id)
        assertEquals(1, loaded.find("行", "xing")?.position)
        assertNull(loaded.find("行", "hang"))
    }

    @Test fun finalSlotDoesNotWrapOrOverwrite() {
        val store = UserDictStore(MemoryStorage())
        store.add("星", "xing", position = 99).getOrThrow()
        assertNull(store.add("行", "xing", position = 99).getOrThrow().position)
        assertEquals(99, store.find("星", "xing")?.position)
    }


    private class MemoryStorage(initial: String? = null) : UserDictStorage {
        var payload: String? = initial
        var writes = 0

        override fun read(): String? = payload

        override fun write(payload: String) {
            this.payload = payload
            writes++
        }
    }

    private fun errorOf(result: Result<UserDictEntry>): UserDictError? =
        (result.exceptionOrNull() as? UserDictException)?.error

    @Test
    fun add_persistsEntryAndReloadsIt() {
        val storage = MemoryStorage()
        val store = UserDictStore(storage)
        val result = store.add("你好", "Nihao", 20)

        assertTrue(result.isSuccess)
        assertEquals(UserDictEntry("你好", "nihao", 20), result.getOrThrow())
        assertNotNull(storage.payload)

        val reloaded = UserDictStore(storage)
        assertEquals(listOf(UserDictEntry("你好", "nihao", 20)), reloaded.entries())
    }

    @Test
    fun add_duplicatePairIsRejectedAfterNormalization() {
        val store = UserDictStore(MemoryStorage())
        assertTrue(store.add("你好", "nihao").isSuccess)

        val duplicate = store.add(" 你好 ", " NIHAO ", 5)

        assertEquals(UserDictError.DUPLICATE_WORD, errorOf(duplicate))
        assertEquals(1, store.size())
    }

    @Test
    fun loadV1PreservesBothCodesAndTheirOriginalWeights() {
        val storage = MemoryStorage(
            """{"version":1,"entries":[{"word":"行家","code":"Hangjia","weight":20},{"word":"行家","code":"xingjia","weight":31}]}"""
        )
        assertEquals(
            listOf(UserDictEntry("行家", "xingjia", 31), UserDictEntry("行家", "hangjia", 20)),
            UserDictStore(storage).entries(),
        )
    }

    @Test
    fun add_wordLongerThan32CodePointsIsRejected() {
        val store = UserDictStore(MemoryStorage())

        assertEquals(UserDictError.WORD_TOO_LONG, errorOf(store.add("好".repeat(33))))
        assertTrue(store.add("好".repeat(32)).isSuccess)
    }

    @Test
    fun add_emptyWordIsRejected() {
        val store = UserDictStore(MemoryStorage())

        assertEquals(UserDictError.EMPTY_WORD, errorOf(store.add("")))
        assertEquals(UserDictError.EMPTY_WORD, errorOf(store.add("   ")))
        assertTrue(store.isEmpty())
    }

    @Test
    fun add_rejectsDigitsPunctuationEmojiAndSpaces() {
        val store = UserDictStore(MemoryStorage())

        listOf("hello1", "你好！", "hello world", "🙂", "a,b").forEach { bad ->
            assertEquals("expected rejection for \"$bad\"", UserDictError.ILLEGAL_WORD, errorOf(store.add(bad)))
        }
        assertTrue(store.add("hello你好").isSuccess)
    }

    @Test
    fun add_rejectsIllegalPinyinCodes() {
        val store = UserDictStore(MemoryStorage())

        listOf("ni hao", "ni-hao", "nihao1", "nihao2").forEach { bad ->
            assertEquals("expected rejection for \"$bad\"", UserDictError.ILLEGAL_CODE, errorOf(store.add("你好", bad)))
        }
        assertEquals(
            UserDictError.ILLEGAL_CODE,
            errorOf(store.add("你好", "a".repeat(UserDictStore.MAX_CODE_LENGTH + 1)))
        )
        assertTrue(store.isEmpty())
    }

    @Test
    fun add_lowercasesCodeAndAllowsMixedWord() {
        val store = UserDictStore(MemoryStorage())

        val result = store.add("hello世界", "NiHao", 30)

        assertTrue(result.isSuccess)
        assertEquals(UserDictEntry("hello世界", "nihao", 30), result.getOrThrow())
        assertEquals("", store.add("abc").getOrThrow().code)
    }

    @Test
    fun add_rejectsWeightsOutsideRange() {
        val store = UserDictStore(MemoryStorage())

        assertEquals(UserDictError.WEIGHT_OUT_OF_RANGE, errorOf(store.add("你好", weight = 0)))
        assertEquals(
            UserDictError.WEIGHT_OUT_OF_RANGE,
            errorOf(store.add("你好", weight = UserDictStore.MAX_WEIGHT + 1))
        )
        assertTrue(store.add("你好", weight = UserDictStore.MIN_WEIGHT).isSuccess)
        assertTrue(store.add("世界", weight = UserDictStore.MAX_WEIGHT).isSuccess)
    }

    @Test
    fun entries_sortedByWeightDescendingThenWord() {
        val store = UserDictStore(MemoryStorage())
        store.add("charlie", weight = 20)
        store.add("apple", weight = 20)
        store.add("zulu", weight = 50)
        store.add("bravo", weight = 5)

        assertEquals(listOf("zulu", "apple", "charlie", "bravo"), store.entries().map { it.word })
    }

    @Test
    fun updateWeight_changesValueAndPersists() {
        val storage = MemoryStorage()
        val store = UserDictStore(storage)
        store.add("你好", "nihao", 10)

        val updated = store.updateWeight(" 你好 ", 60)

        assertTrue(updated.isSuccess)
        assertEquals(60, updated.getOrThrow().weight)
        assertEquals(60, UserDictStore(storage).find("你好")?.weight)
    }

    @Test
    fun updateWeight_rejectsUnknownWordAndInvalidWeight() {
        val store = UserDictStore(MemoryStorage())
        store.add("你好", weight = 10)

        assertEquals(UserDictError.WORD_NOT_FOUND, errorOf(store.updateWeight("世界", 20)))
        assertEquals(UserDictError.WEIGHT_OUT_OF_RANGE, errorOf(store.updateWeight("你好", 0)))
        assertEquals(10, store.find("你好")?.weight)
    }

    @Test
    fun remove_deletesEntryAndReportsMissing() {
        val storage = MemoryStorage()
        val store = UserDictStore(storage)
        store.add("你好", weight = 10)

        assertTrue(store.remove("你好"))
        assertFalse(store.remove("你好"))
        assertTrue(store.isEmpty())
        assertTrue(UserDictStore(storage).isEmpty())
    }

    @Test
    fun clear_emptiesStoreAndPersistsEmptyState() {
        val storage = MemoryStorage()
        val store = UserDictStore(storage)
        store.add("你好", weight = 10)
        store.add("世界", weight = 20)

        store.clear()

        assertTrue(store.isEmpty())
        assertTrue(UserDictStore(storage).isEmpty())
        assertTrue(store.add("新词", weight = 5).isSuccess)
        assertEquals(1, UserDictStore(storage).size())
    }

    @Test
    fun upsert_replacesOnlyTheMatchingEntry() {
        val store = UserDictStore(MemoryStorage())
        store.add("你好", weight = 10)

        val result = store.upsert("你好", "nh", 80)

        assertTrue(result.isSuccess)
        assertEquals(UserDictEntry("你好", "nh", 80), result.getOrThrow())
        assertEquals(2, store.size())
        assertEquals(70, store.upsert("你好", "NH", 70).getOrThrow().weight)
        assertEquals(2, store.size())
    }

    @Test
    fun load_ignoresCorruptedPayload() {
        val storage = MemoryStorage("{not json")
        val store = UserDictStore(storage)

        assertTrue(store.isEmpty())
        assertTrue(store.add("你好").isSuccess)
    }

    @Test
    fun load_clampsOutOfRangeStoredWeight() {
        val storage = MemoryStorage(
            """{"version":1,"entries":[{"word":"你好","code":"nh","weight":500}]}"""
        )

        val entry = UserDictStore(storage).find("你好")

        assertNotNull(entry)
        assertEquals(UserDictStore.MAX_WEIGHT, entry?.weight)
        assertEquals("nh", entry?.code)
    }

    @Test
    fun load_dropsMalformedStoredRowsButKeepsValidOnes() {
        val storage = MemoryStorage(
            """{"version":1,"entries":[{"word":"","code":"","weight":10},{"word":"你好","code":"nh","weight":20},{"word":"bad!","code":"","weight":10}]}"""
        )
        val store = UserDictStore(storage)

        assertEquals(listOf("你好"), store.entries().map { it.word })
        assertNull(store.find("bad!"))
    }
}
