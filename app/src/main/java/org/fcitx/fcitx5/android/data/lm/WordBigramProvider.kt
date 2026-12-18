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

package org.fcitx.fcitx5.android.data.lm

import android.content.Context
import timber.log.Timber
import java.nio.ByteBuffer

/** Share the APK mapping across independent readers without copying the table to files/lm. */
internal object WordBigramProvider {
    @Volatile private var table: WordBigram? = null

    private fun read(context: Context): WordBigram {
        val name = RankingAssets.BIGRAM
        return runCatching {
            val buffer = runCatching { RankingAssets.map(context, name) }.getOrElse {
                // Compatibility with packages that still compress binary assets.
                context.assets.open("ranking/$name").use { ByteBuffer.wrap(it.readBytes()) }
            }
            WordBigram.load(buffer)
        }.onFailure { Timber.w(it, "word bigram load failed") }.getOrElse { WordBigram.unloaded() }
    }

    @Synchronized
    fun install(context: Context) {
        if (table?.isLoaded == true) return
        val app = context.applicationContext
        table = read(app)
        if (table?.isLoaded == true) RankingAssets.retireBigram(app.filesDir)
    }

    fun get(): WordBigram? = table

    fun openIndependent(context: Context): WordBigram =
        table?.openIndependent() ?: read(context.applicationContext)
}
