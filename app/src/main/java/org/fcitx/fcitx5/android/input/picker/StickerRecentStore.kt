/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication

/**
 * Persistent "recently sent stickers" list for the strip above the emoji grid.
 *
 * [org.fcitx.fcitx5.android.data.RecentlyUsed] already stores every inserted entry, but its list is
 * shared with text emoji and carries no sticker-specific cap. The strip wants only stickers, in
 * send order, capped at [Limit]; keeping it here leaves the shared recent page untouched.
 */
object StickerRecentStore {

    const val Limit = 30

    private const val PreferenceName = "picker_sticker_recent"
    private const val Key = "recent"

    private val prefs by lazy {
        FcitxApplication.getInstance().directBootAwareContext
            .getSharedPreferences(PreferenceName, Context.MODE_PRIVATE)
    }

    fun record(assetPath: String) {
        if (assetPath.isEmpty()) return
        val updated = (listOf(assetPath) + recent().filterNot { it == assetPath }).take(Limit)
        prefs.edit { putString(Key, Json.encodeToString<List<String>>(updated)) }
    }

    fun recent(): List<String> {
        val raw = prefs.getString(Key, "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return try {
            Json.decodeFromString<List<String>>(raw)
        } catch (_: Exception) {
            prefs.edit { remove(Key) }
            emptyList()
        }
    }
}
