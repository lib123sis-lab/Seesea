/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker

/**
 * G24: reads both halves of the personal dictionary and keeps them consistent.
 *
 * Two stores answer different questions and are merged here:
 * - [UserDictStore] holds the words the user curated by hand (word, optional pinyin code, weight);
 * - [UserCandidateRanker] holds the words the IME learned, persisted in
 *   `files/user-ranking/usage.tsv`.
 *
 * A curated pair shadows the same learned word and code. Editing a learned row promotes that
 * pair, deleting a row drops that pair from both stores, and clearing the page wipes both tables.
 *
 * Curated entries are also mirrored into the ranker so an edited weight really changes the
 * candidate boost used by the IME; the weight is converted to a learned "count" with
 * [WEIGHT_PER_COUNT] (weight 10 ≈ one selection, weight 99 ≈ a very strong preference). Rows that
 * have no pinyin code cannot be boosted, so they stay page-only.
 */
class PersonalDictionaryRepository(
    private val store: UserDictStore,
    private val ranker: UserCandidateRanker,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** One row of the page: either curated or learned. */
    data class Row(
        val word: String,
        val code: String,
        val weight: Int,
        val learned: Boolean,
        val count: Double,
        val phraseOrder: Int? = null,
        val phraseOnly: Boolean = false,
        val correctionKey: String? = null,
        val candidatePin: Boolean = false,
        val translation: String = "",
        val position: Int? = null,
        val batchId: String? = null,
    )

    internal fun phraseTranslations() = store.phraseTranslations()

    internal fun changePhraseTranslation(old: Row?, word: String, code: String, translation: String) =
        store.changePhraseTranslation(old?.let { UserDictKey.of(it.word, it.code) }, UserDictKey.of(word, code), translation)

    /** Curated + learned rows, highest weight first, then word and code. */
    internal fun personalRows(): List<Row> = synchronized(store) {
        val membership = store.batchMembership()
        store.entries().map { rowOf(it).copy(batchId = membership[it.key]) }.sortedWith(ROW_ORDER)
    }

    internal fun clearPersonalRows() = synchronized(store) {
        val keys = store.entries().mapTo(HashSet()) { it.key }
        store.clear()
        mirrorEdits(forget = keys)
    }

    fun rows(): List<Row> = synchronized(store) {
        val curated = store.entries()
        val membership = store.batchMembership()
        val curatedKeys = curated.mapTo(HashSet()) { it.key }
        val rows = ArrayList<Row>(curated.size)
        curated.forEach { entry ->
            rows += rowOf(entry).copy(batchId = membership[entry.key])
        }
        learnedRows().forEach { learned ->
            if (UserDictKey.of(learned.word, learned.code) in curatedKeys) return@forEach
            rows += Row(
                word = learned.word,
                code = learned.code,
                weight = weightOf(learned.count),
                learned = true,
                count = learned.count,
            )
        }
        rows.sortedWith(ROW_ORDER)
    }

    fun add(
        word: String,
        code: String = "",
        weight: Int = UserDictStore.DEFAULT_WEIGHT,
        translation: String = "",
        position: Int? = null,
    ): Result<Row> = synchronized(store) {
        val candidate = UserDictEntry(word, code, weight)
        val error = UserDictStore.validateFields(candidate) ?: store.find(word, code)?.takeUnless { it.key in store.batchMembership() }?.let {
            UserDictValidationError.DuplicateEntry(it.word, it.code)
        }
        // G24 keeps the pinyin code optional in the add dialog, so EmptyCode is the single kernel
        // error this call site accepts; the TSV importer rejects it (see [UserDictValidation]).
        if (error != null && error != UserDictValidationError.EmptyCode) {
            return@synchronized Result.failure(UserDictValidationException(error))
        }
        store.add(word, code, weight, translation, position).map(::mirrorRow)
    }

    /**
     * E6: imports a batch; see [UserDictStore.importEntries] for the validate-then-write rule.
     *
     * The ranker mirror is refreshed once for the whole batch (and only when something was
     * actually written), so a large import never rewrites `usage.tsv` row by row.
     */
    fun importEntries(toImport: List<UserDictEntry>, batchName: String = ""): UserDictImportResult = synchronized(store) {
        val result = store.importEntries(toImport, batchName)
        mirrorEdits(result.imported)
        result
    }

    /**
     * Sets the weight of [word]; a learned-only word is promoted to a curated entry so the
     * explicit weight survives the next merge.
     */
    fun updateWeight(word: String, weight: Int): Result<Row> = synchronized(store) {
        val key = UserDictStore.normalizeWord(word)
        val existing = store.find(key)
        val result = if (existing != null) {
            store.updateWeight(key, existing.code, weight)
        } else {
            val code = learnedRows().firstOrNull { it.word == key }?.code.orEmpty()
            store.upsert(key, code, weight)
        }
        result.map(::mirrorRow)
    }

    fun updateWeight(row: Row, weight: Int): Result<Row> = synchronized(store) {
        val key = UserDictKey.of(row.word, row.code)
        val result = when {
            store.find(key.word, key.code) != null -> store.updateWeight(key.word, key.code, weight)
            row.learned && hasLearnedPair(key) -> store.upsert(key.word, key.code, weight)
            else -> Result.failure(UserDictException(UserDictError.WORD_NOT_FOUND))
        }
        result.map(::mirrorRow)
    }

    fun importBatches(): List<UserDictBatch> = store.importBatches()

    fun removeBatch(id: String): Int = synchronized(store) {
        val removed = store.removeBatch(id)
        if (removed.isNotEmpty()) mirrorEdits(forget = removed)
        removed.size
    }

    /** Preserve other readings of the same word when its spelling or code changes. */
    internal fun editPair(row: Row, word: String, code: String, weight: Int, translation: String = row.translation, position: Int? = row.position) = synchronized(store) {
        val key = UserDictKey.of(row.word, row.code)
        if (row.learned && !hasLearnedPair(key)) throw UserDictException(UserDictError.WORD_NOT_FOUND)
        val newKey = UserDictKey.of(word, code)
        if (newKey != key && hasLearnedPair(newKey)) throw UserDictException(UserDictError.DUPLICATE_WORD)
        val saved = store.replacePair(key, row.learned || row.phraseOnly, word, code, weight, translation, position, row.phraseOnly)
        mirrorEdits(listOf(saved), if (key == saved.key) emptySet() else setOf(key))
        rowOf(saved)
    }
    /** Removes every pronunciation when the caller explicitly supplies only a word. */
    fun remove(word: String): Boolean = synchronized(store) {
        val normalized = UserDictStore.normalizeWord(word)
        val learned = learnedRows().filter { it.word == normalized }
        val removed = store.remove(normalized)
        mirrorEdits(forget = learned.mapTo(HashSet()) { UserDictKey.of(it.word, it.code) })
        removed || learned.isNotEmpty()
    }

    fun remove(row: Row): Boolean = synchronized(store) {
        val key = UserDictKey.of(row.word, row.code)
        val learned = hasLearnedPair(key)
        val curated = store.remove(key.word, key.code)
        if (learned || curated) mirrorEdits(forget = setOf(key))
        learned || curated
    }

    /** Wipes both stores; the confirmation dialog lives in the UI layer. */
    fun clear() = synchronized(store) {
        store.clear()
        runCatching { ranker.replaceAll(emptyList()) }
        Unit
    }

    private fun rowOf(entry: UserDictEntry) =
        Row(entry.word, entry.code, entry.weight, learned = false, count = 0.0, translation = entry.translation, position = entry.position)

    private fun learnedRows(): List<UserCandidateRanker.Entry> =
        runCatching { ranker.entries() }.getOrDefault(emptyList())

    private fun hasLearnedPair(key: UserDictKey): Boolean =
        key.code.isNotEmpty() && learnedRows().any { UserDictKey.of(it.word, it.code) == key }

    private fun mirrorRow(entry: UserDictEntry): Row {
        mirrorEdits(listOf(entry))
        return rowOf(entry)
    }

    private fun mirrorEdits(curated: List<UserDictEntry> = emptyList(), forget: Set<UserDictKey> = emptySet()) {
        val now = clock()
        val entries = curated.filter { it.code.isNotEmpty() }.map { entry ->
            UserCandidateRanker.Entry(entry.code, entry.word, countOf(entry.weight), now)
        }
        val forgotten = forget.filter { it.code.isNotEmpty() }.mapTo(HashSet()) { it.code to it.word }
        if (entries.isNotEmpty() || forgotten.isNotEmpty()) {
            runCatching { ranker.editPersonalDictionary(entries, forgotten) }
        }
    }

    companion object {

        /** A weight of 10 is worth one learned selection. */
        const val WEIGHT_PER_COUNT = 10.0

        private val ROW_ORDER =
            compareByDescending<Row> { it.weight }.thenBy { it.word }.thenBy { it.code }

        fun countOf(weight: Int): Double = weight / WEIGHT_PER_COUNT

        fun weightOf(count: Double): Int =
            count.coerceIn(1.0, UserDictStore.MAX_WEIGHT.toDouble()).toInt()
    }
}
