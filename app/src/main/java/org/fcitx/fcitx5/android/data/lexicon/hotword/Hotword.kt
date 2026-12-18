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

package org.fcitx.fcitx5.android.data.lexicon.hotword

/**
 * Category of a hotword entry, mirroring the fourth column of `words.tsv`.
 *
 * The labels are the ones written by `tools/hotword/build_pack.mjs`; keep them in sync instead of
 * translating them, the pack format is data and must not depend on the UI locale.
 */
internal enum class HotwordCategory(val label: String) {
    PLACE("地名"),
    BRAND("品牌"),
    APP("App"),
    PERSON("人名"),
    NETWORK("网络"),
    WORK("文娱"),
    GENERAL("综合");

    companion object {
        fun fromLabel(label: String): HotwordCategory? = entries.firstOrNull { it.label == label }
    }
}

/**
 * One entry of a hotword pack.
 *
 * [pinyin] is lowercase, has no spaces and no apostrophes (e.g. `xingba`), which lets the
 * 26-key candidate source match it with a simple `startsWith`. [weight] is a relative score in
 * `0..100` – the source sorts by it, so a pack author can push a word over a homophone.
 */
internal data class Hotword(
    val word: String,
    val pinyin: String,
    val weight: Float,
    val category: HotwordCategory,
)
