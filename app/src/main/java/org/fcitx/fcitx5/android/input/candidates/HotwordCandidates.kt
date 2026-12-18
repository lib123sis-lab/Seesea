/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import org.fcitx.fcitx5.android.data.lexicon.hotword.HotwordBuiltin
import org.fcitx.fcitx5.android.data.lexicon.hotword.HotwordRepository
import timber.log.Timber

/**
 * Bridge between the hotword pack repository and the candidate strip.
 *
 * The repository is pure Kotlin and lives off the keyboard thread; the strip only ever reads the
 * in-memory snapshot, so a cold install cannot block a keystroke.
 */
internal object HotwordCandidates {

    @Volatile
    private var repository: HotwordRepository? = null

    fun install(context: Context) {
        runCatching {
            repository = HotwordBuiltin.repository(context.applicationContext).also { it.prewarm() }
        }.onFailure { Timber.w(it, "hotword repository init failed") }
    }

    fun prominentApps(): Set<String> = repository?.prominentApps().orEmpty()

    fun isLoaded(): Boolean = repository != null

    /** Words for an exact pinyin code, strip order preserved by the pack's weight. */
    fun lookup(pinyin: String, limit: Int = 3): List<String> {
        val repo = repository ?: return emptyList()
        if (pinyin.isBlank()) return emptyList()
        return runCatching {
            repo.lookupExact(pinyin, limit).map { it.word }
        }.onFailure { Timber.w(it, "hotword lookup failed") }.getOrNull().orEmpty()
    }
}
