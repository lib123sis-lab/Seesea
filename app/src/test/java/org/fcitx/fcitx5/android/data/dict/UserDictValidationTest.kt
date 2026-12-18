/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E6: rules of the shared [UserDictValidation] kernel and the two call-site policies around it.
 *
 * The kernel is pure Kotlin, so these tests need no Android: the import-policy cases use the
 * in-memory [UserDictStorage] / [UserCandidateRanker.Storage] implementations below.
 */
class UserDictValidationTest {

    private class DictStorage : UserDictStorage {
        var payload: String? = null
        var writes = 0
        var writeFailure: java.io.IOException? = null

        override fun read(): String? = payload

        override fun write(payload: String) {
            writeFailure?.let { throw it }
            this.payload = payload
            writes++
        }
    }

    private class RankerStorage : UserCandidateRanker.Storage {
        var payload: String? = null
        var writes = 0

        override fun read(): String? = payload

        override fun write(content: String) {
            payload = content
            writes++
        }
    }

    private fun entry(word: String, code: String) = UserDictEntry(word, code)

    // ---------- single entry ----------

    @Test
    fun emptyWordIsRejected() {
        assertEquals(
            UserDictValidationError.EmptyWord,
            UserDictValidation.validate(entry("   ", "nihao"), emptyList()),
        )
    }

    @Test
    fun emptyCodeIsRejected() {
        // validate() itself is strict; PersonalDictionaryRepository.add is the call site that
        // tolerates EmptyCode for G24's optional-code UX.
        assertEquals(
            UserDictValidationError.EmptyCode,
            UserDictValidation.validate(entry("你好", ""), emptyList()),
        )
        assertEquals(
            UserDictValidationError.EmptyCode,
            UserDictValidation.validate(entry("你好", "   "), emptyList()),
        )
    }

    @Test
    fun wordTooLongIsRejected() {
        assertEquals(
            UserDictValidationError.WordTooLong(UserDictValidation.MAX_WORD_CODEPOINTS),
            UserDictValidation.validate(entry("字".repeat(33), "zi"), emptyList()),
        )
    }

    @Test
    fun wordAtTheLimitIsAccepted() {
        assertNull(UserDictValidation.validate(entry("字".repeat(32), "zi"), emptyList()))
    }

    @Test
    fun fourByteEmojiCountsAsOneCodePoint() {
        // 😀 is 2 UTF-16 chars but a single code point; 32 of them must fit the 32-code-point cap.
        val atLimit = "😀".repeat(32)
        assertEquals(64, atLimit.length)
        assertNull(UserDictValidation.validate(entry(atLimit, "emoji"), emptyList()))

        assertEquals(
            UserDictValidationError.WordTooLong(UserDictValidation.MAX_WORD_CODEPOINTS),
            UserDictValidation.validate(entry("😀".repeat(33), "emoji"), emptyList()),
        )
    }

    @Test
    fun codeTooLongIsRejected() {
        assertEquals(
            UserDictValidationError.CodeTooLong(UserDictValidation.MAX_CODE_LENGTH),
            UserDictValidation.validate(entry("你好", "a".repeat(33)), emptyList()),
        )
        assertNull(UserDictValidation.validate(entry("你好", "a".repeat(32)), emptyList()))
    }

    @Test
    fun duplicateSameWordAndCodeIsRejected() {
        val existing = listOf(entry("你好", "nihao"))

        assertEquals(
            UserDictValidationError.DuplicateEntry("你好", "nihao"),
            UserDictValidation.validate(entry("你好", "nihao"), existing),
        )
    }

    @Test
    fun sameWordWithDifferentCodeIsNotDuplicate() {
        // The kernel's duplicate key is the whole (word, code) pair, not the word alone.
        val existing = listOf(entry("你好", "nihao"))

        assertNull(UserDictValidation.validate(entry("你好", "nihao2"), existing))
    }

    @Test
    fun sameCodeWithDifferentWordIsNotDuplicate() {
        val existing = listOf(entry("你好", "nihao"))

        assertNull(UserDictValidation.validate(entry("世界", "nihao"), existing))
    }

    @Test
    fun controlCharactersAreRejected() {
        listOf("你\n好", "你\t好", "你\u0000好", "你\u007F好").forEach { word ->
            assertEquals(
                "expected control char to be rejected in ${word.replace("\n", "\\n")}",
                UserDictValidationError.UnsupportedWordCharacters,
                UserDictValidation.validate(entry(word, "nihao"), emptyList()),
            )
        }
    }

    @Test
    fun wordAndCodeAreTrimmedBeforeChecking() {
        // " 你好 " / " nihao " must both validate and match the trimmed existing pair.
        assertNull(UserDictValidation.validate(entry(" 你好 ", " nihao "), emptyList()))

        assertEquals(
            UserDictValidationError.DuplicateEntry("你好", "nihao"),
            UserDictValidation.validate(entry(" 你好 ", " nihao "), listOf(entry("你好", "nihao"))),
        )
    }

    @Test
    fun firstErrorWinsInDocumentedOrder() {
        // Word errors are checked before code errors, so an empty word wins over an empty code.
        assertEquals(
            UserDictValidationError.EmptyWord,
            UserDictValidation.validate(entry("", ""), emptyList()),
        )
        assertEquals(
            UserDictValidationError.WordTooLong(UserDictValidation.MAX_WORD_CODEPOINTS),
            UserDictValidation.validate(entry("字".repeat(33), ""), emptyList()),
        )
    }

    // ---------- batch ----------

    @Test
    fun emptyBatchProducesNoRejections() {
        assertTrue(UserDictValidation.validateBatch(emptyList(), emptyList()).isEmpty())
        assertTrue(UserDictValidation.validateBatch(emptyList(), listOf(entry("你好", "nihao"))).isEmpty())
        val filtered = UserDictValidation.filterBatch(emptyList(), emptyList())
        assertTrue(filtered.accepted.isEmpty())
        assertTrue(filtered.rejected.isEmpty())
    }

    @Test
    fun batchInternalDuplicateReportsTheSecondRow() {
        val batch = listOf(entry("你好", "nihao"), entry("你好", "nihao"))

        val rejected = UserDictValidation.validateBatch(batch, emptyList())

        assertEquals(1, rejected.size)
        assertEquals(batch[1], rejected.single().first)
        assertEquals(
            UserDictValidationError.DuplicateEntry("你好", "nihao"),
            rejected.single().second,
        )
    }

    @Test
    fun batchDuplicateComparisonUsesTheStoredLowercaseCode() {
        val first = entry("你好", " NiHao ")
        val duplicate = entry(" 你好 ", "nihao")
        val filtered = UserDictValidation.filterBatch(listOf(first, duplicate), emptyList())
        assertEquals(listOf(first), filtered.accepted)
        assertEquals(
            listOf(duplicate to UserDictValidationError.DuplicateEntry("你好", "nihao")),
            filtered.rejected,
        )
    }

    @Test
    fun batchDuplicateAgainstExistingTableIsRejected() {
        val existing = listOf(entry("你好", "nihao"))
        val batch = listOf(entry("你好", "nihao"), entry("世界", "shijie"))

        val filtered = UserDictValidation.filterBatch(batch, existing)

        assertEquals(listOf(entry("世界", "shijie")), filtered.accepted)
        assertEquals(
            listOf(
                entry("你好", "nihao") to
                        UserDictValidationError.DuplicateEntry("你好", "nihao"),
            ),
            filtered.rejected,
        )
    }

    @Test
    fun batchKeepsInputOrderAndMixesValidAndInvalid() {
        val validA = entry("甲", "jia")
        val emptyWord = entry("  ", "kong")
        val validB = entry("乙", "yi")
        val emptyCode = entry("丙", "")
        val batch = listOf(validA, emptyWord, validB, emptyCode)

        val filtered = UserDictValidation.filterBatch(batch, emptyList())

        assertEquals(listOf(validA, validB), filtered.accepted)
        assertEquals(listOf(emptyWord, emptyCode), filtered.rejected.map { it.first })
        assertEquals(
            listOf(
                UserDictValidationError.EmptyWord,
                UserDictValidationError.EmptyCode,
            ),
            filtered.rejected.map { it.second },
        )
    }

    // ---------- call-site policies ----------

    @Test
    fun addToleratesEmptyCodeWhileImportRejectsIt() {
        val store = UserDictStore(DictStorage())
        val repository = PersonalDictionaryRepository(store, UserCandidateRanker(RankerStorage()))

        assertTrue(repository.add("无码词", "", 30).isSuccess)

        val imported = store.importEntries(listOf(entry("导入词", "")))

        assertTrue(imported.imported.isEmpty())
        assertEquals(
            listOf(entry("导入词", "") to UserDictValidationError.EmptyCode),
            imported.skipped,
        )
    }

    @Test
    fun importPreservesBothCodesAndRejectsTheSamePair() {
        val store = UserDictStore(DictStorage())
        val original = store.add("你好", "nihao").getOrThrow()
        val variant = entry("你好", "nihaob")

        val result = store.importEntries(listOf(variant, entry("你好", "NIHAOB")))

        assertEquals(listOf(variant), result.imported)
        assertEquals(
            UserDictValidationError.DuplicateEntry("你好", "nihaob"),
            result.skipped.single().second,
        )
        assertEquals(listOf(original, variant), store.entries())
    }

    @Test
    fun importPersistsExactlyOnceForTheWholeBatch() {
        val storage = DictStorage()
        val store = UserDictStore(storage)

        val result = store.importEntries(listOf(entry("甲", "jia"), entry("乙", "yi")))

        assertEquals(2, result.imported.size)
        assertEquals(1, storage.writes)
    }

    @Test
    fun invalidWeightDoesNotReserveAnImportKey() {
        val storage = DictStorage()
        val store = UserDictStore(storage)
        val rejected = UserDictEntry("测试词", "ceshici", 0)
        val accepted = UserDictEntry("测试词", "ceshici", 41)
        val result = store.importEntries(listOf(rejected, accepted))

        assertEquals(listOf(accepted), result.imported)
        assertEquals(listOf(rejected to UserDictError.WEIGHT_OUT_OF_RANGE), result.legacySkipped)
        assertTrue(result.skipped.isEmpty())
        assertEquals(listOf(accepted), UserDictStore(storage).entries())
        assertEquals(1, storage.writes)
    }

    @Test
    fun failedImportWriteLeavesPreviouslyStoredRowsAndAllowsRetry() {
        val storage = DictStorage()
        val store = UserDictStore(storage)
        val existing = UserDictEntry("你好", "nihao", 25)
        val added = entry("世界", "shijie")
        store.add(existing.word, existing.code, existing.weight).getOrThrow()
        val before = storage.payload
        val failure = java.io.IOException("Simulated storage failure")
        storage.writeFailure = failure

        assertEquals(failure, runCatching { store.importEntries(listOf(added)) }.exceptionOrNull())
        assertEquals(listOf(existing), store.entries())
        assertEquals(before, storage.payload)

        storage.writeFailure = null
        assertEquals(listOf(added), store.importEntries(listOf(added)).imported)
        assertEquals(listOf(existing, added), UserDictStore(storage).entries())
    }

    @Test
    fun importWithOnlyRejectedRowsDoesNotWrite() {
        val storage = DictStorage()
        val store = UserDictStore(storage)

        val result = store.importEntries(listOf(entry("", "x"), entry("词", "")))

        assertTrue(result.imported.isEmpty())
        assertEquals(
            listOf(UserDictValidationError.EmptyWord, UserDictValidationError.EmptyCode),
            result.skipped.map { it.second },
        )
        assertEquals(0, storage.writes)
    }
}
