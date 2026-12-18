/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

/**
 * Why a personal-dictionary entry was rejected by the shared kernel
 * [UserDictValidation]. [UserDictStore] also validates supported characters and weight.
 */
sealed interface UserDictValidationError {

    /** The word is empty after trimming. */
    object EmptyWord : UserDictValidationError

    /** The word is longer than [limit] Unicode code points. */
    data class WordTooLong(val limit: Int) : UserDictValidationError

    /** The code is empty after trimming. */
    object EmptyCode : UserDictValidationError

    /** The code is longer than [limit] characters. */
    data class CodeTooLong(val limit: Int) : UserDictValidationError

    /** The same `(word, code)` pair is already present (in the store or earlier in the batch). */
    data class DuplicateEntry(val word: String, val code: String) : UserDictValidationError

    /** The word contains characters the kernel refuses to store, currently ISO control characters. */
    object UnsupportedWordCharacters : UserDictValidationError
}

/**
 * Thrown when an entry fails [UserDictValidation] before reaching [UserDictStore].
 *
 * The add path uses this to keep the kernel's first error (instead of flattening it into
 * [UserDictError]), so the settings page can point at the offending input field.
 */
class UserDictValidationException(val error: UserDictValidationError) : Exception(error.toString())

/**
 * E6: one validation core for every path that writes a personal-dictionary entry.
 *
 * Two call sites share these rules but apply one deliberate policy difference:
 *
 * - **Add-entry UI** ([PersonalDictionaryRepository.add]) treats [UserDictValidationError.EmptyCode]
 *   as acceptable: G24's optional pinyin code is part of the edit dialog's UX, so a word without a
 *   code is saved with `code = ""`.
 * - **TSV import** ([UserDictStore.importEntries]) rejects an empty code. The file format has an explicit
 *   code column; a missing code is a malformed line, not a code-less word.
 *
 * Both call sites share [validateFields] before applying the store's character and weight rules.
 * Each word and normalized code pair has its own curated row.
 *
 * Rules, in evaluation order (the first failure wins):
 * 1. word, trimmed, must not be empty;
 * 2. word must be at most [MAX_WORD_CODEPOINTS] code points — an emoji is one code point even
 *    when it takes two UTF-16 chars, matching [UserDictStore]'s counting;
 * 3. word must not contain any [Char.isISOControl] character — pasted line breaks, tabs and
 *    other invisible separators are never part of a real word;
 * 4. code, trimmed, must not be empty;
 * 5. code must be at most [MAX_CODE_LENGTH] characters;
 * 6. for pair comparisons, the trimmed word and normalized code must not already exist.
 */
object UserDictValidation {

    /**
     * Word ceiling, in Unicode code points.
     *
     * Equal to [UserDictStore.MAX_WORD_LENGTH] on purpose: the storage implementation does not
     * need to be walled off here, its letter-only rule is the additional gate.
     */
    const val MAX_WORD_CODEPOINTS = UserDictStore.MAX_WORD_LENGTH

    /** Code ceiling, in characters after normalization. */
    const val MAX_CODE_LENGTH = UserDictStore.MAX_CODE_LENGTH

    /**
     * Validates one entry, returning the first error or `null` when it is valid.
     *
     * [existing] is compared by trimmed word and lowercased code; it is not mutated.
     */
    fun validate(entry: UserDictEntry, existing: List<UserDictEntry>): UserDictValidationError? {
        validateFields(entry)?.let { return it }
        val key = entry.key
        return if (existing.any { it.key == key }) {
            UserDictValidationError.DuplicateEntry(key.word, key.code)
        } else null
    }

    /**
     * Validates a batch that is about to be imported on top of [existing].
     *
     * The result keeps the input order and contains only the rejected entries. When two rows of
     * the batch repeat the same `(word, code)`, the **second** one is reported as
     * [UserDictValidationError.DuplicateEntry] instead of being silently merged, so the import
     * summary's "skipped N" matches the number of rows the user can see in the file.
     */
    fun validateBatch(
        entries: List<UserDictEntry>,
        existing: List<UserDictEntry>,
    ): List<Pair<UserDictEntry, UserDictValidationError>> = filterBatch(entries, existing).rejected

    /**
     * Splits [entries] into accepted / rejected in one pass, using the same rules as [validate].
     *
     * Persistence additionally checks the supported characters and weight for each row.
     */
    fun filterBatch(entries: List<UserDictEntry>, existing: List<UserDictEntry>): UserDictBatchResult {
        val accepted = ArrayList<UserDictEntry>(entries.size)
        val rejected = ArrayList<Pair<UserDictEntry, UserDictValidationError>>()
        val seen = existing.mapTo(HashSet()) { it.key }
        entries.forEach { entry ->
            val error = validateFields(entry)
            val key = entry.key
            if (error != null) {
                rejected += entry to error
            } else if (seen.add(key)) {
                accepted += entry
            } else {
                rejected += entry to UserDictValidationError.DuplicateEntry(key.word, key.code)
            }
        }
        return UserDictBatchResult(accepted, rejected)
    }

    internal fun validateFields(entry: UserDictEntry, limit: Int = MAX_WORD_CODEPOINTS): UserDictValidationError? {
        val word = entry.word.trim()
        if (word.isEmpty()) return UserDictValidationError.EmptyWord
        if (word.codePointCount(0, word.length) > limit) {
            return UserDictValidationError.WordTooLong(limit)
        }
        if (word.any { it.isISOControl() }) {
            return UserDictValidationError.UnsupportedWordCharacters
        }
        val code = UserDictStore.normalizeCode(entry.code)
        if (code.isEmpty()) return UserDictValidationError.EmptyCode
        if (code.length > MAX_CODE_LENGTH) {
            return UserDictValidationError.CodeTooLong(MAX_CODE_LENGTH)
        }
        return null
    }

}

/** Result of [UserDictValidation.filterBatch]. */
data class UserDictBatchResult(
    val accepted: List<UserDictEntry>,
    val rejected: List<Pair<UserDictEntry, UserDictValidationError>>,
)
