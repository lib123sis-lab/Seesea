/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.dict

import android.content.Context
import kotlinx.serialization.Serializable

/**
 * G24: one entry of the user-curated personal dictionary.
 *
 * [code] is the optional pinyin code the word is boosted for; it is stored lowercased and empty
 * when the user did not provide one. [weight] is the user-visible priority (1..99) — a larger
 * number ranks the word higher in [UserDictStore.entries] and maps to a stronger candidate boost
 * through [PersonalDictionaryRepository].
 */
@Serializable
data class UserDictEntry(
    val word: String,
    val code: String = "",
    val weight: Int = UserDictStore.DEFAULT_WEIGHT,
    val translation: String = "",
    val position: Int? = null,
)

data class UserDictBatch(val id: String, val name: String, val createdAt: Long, val count: Int)

/** Stable identity for a curated or learned pronunciation. */
@Serializable
internal data class UserDictKey(val word: String, val code: String) {
    companion object {
        fun of(word: String, code: String) =
            UserDictKey(UserDictStore.normalizeWord(word), UserDictStore.normalizeCode(code))
    }
}

internal val UserDictEntry.key: UserDictKey get() = UserDictKey.of(word, code)

/** Persistence port of [UserDictStore]; unit tests inject an in-memory implementation. */
interface UserDictStorage {
    fun read(): String?
    fun write(payload: String)
}

/**
 * `SharedPreferences` backed storage for the curated personal dictionary.
 *
 * The whole dictionary is one small JSON string, so a write is a single atomic preference update
 * instead of a file rename, and no new dependency (DataStore) has to be added.
 */
class SharedPreferencesUserDictStorage(
    context: Context,
    name: String = "user-dict",
) : UserDictStorage {

    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY_PAYLOAD, null)

    override fun write(payload: String) = replace(payload)

    // A null payload removes the key when rolling back a first-time restore.
    internal fun replace(payload: String?) {
        val previous = read()
        if (!prefs.edit().putString(KEY_PAYLOAD, payload).commit()) {
            // A failed commit can still publish the edit to the in-process preferences map.
            prefs.edit().putString(KEY_PAYLOAD, previous).commit()
            throw java.io.IOException("Dictionary preferences write failed")
        }
    }

    private companion object {
        const val KEY_PAYLOAD = "entries"
    }
}
