/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication
import timber.log.Timber

class RecentlyUsed(val type: String, val limit: Int) {

    companion object {
        // for backwords compatibility only
        const val DIR_NAME = "recently_used"
        const val PREFERENCE_NAME = "picker_recently_used"
    }

    private val sharedPreferences = FcitxApplication.getInstance().directBootAwareContext
        .getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)

    private val map = LinkedHashMap<String, Boolean>(limit).apply {
        (migrate() ?: load()).forEach { put(it, true) }
    }

    private val pinnedKey = "$type.pinned"
    private val seededKey = "$type.seeded"

    /**
     * Entries kept at the head of the recent page regardless of newer insertions.
     * Only an explicit [remove] takes them away; normal use never reorders them.
     */
    private val pinned: MutableList<String> = mutableListOf<String>().apply {
        val raw = sharedPreferences.getString(pinnedKey, "") ?: ""
        if (raw.isNotEmpty()) {
            try {
                addAll(Json.decodeFromString<List<String>>(raw))
            } catch (_: Exception) {
                sharedPreferences.edit { remove(pinnedKey) }
            }
        }
    }

    val items: List<String> get() = pinned + map.keys.reversed().filterNot { it in pinned }

    /** True when [item] is held at the head of the recent page. */
    fun isPinned(item: String) = item in pinned

    fun pinFirst(item: String) {
        if (item.isEmpty() || pinned.firstOrNull() == item) return
        pinned.remove(item)
        pinned.add(0, item)
        while (pinned.size > limit) pinned.removeAt(pinned.lastIndex)
        savePinned()
    }

    fun pin(item: String) {
        if (item.isEmpty() || item in pinned) return
        pinned.add(item)
        savePinned()
    }

    fun unpin(item: String) {
        if (!pinned.remove(item)) return
        savePinned()
    }

    /** Pins [item] when it is loose, releases it when it is held; returns the new state. */
    fun togglePin(item: String): Boolean {
        val nowPinned = item !in pinned
        if (nowPinned) pin(item) else unpin(item)
        return nowPinned
    }

    private fun load(): List<String> {
        val rawValue = sharedPreferences.getString(type, "") ?: ""
        if (rawValue.isEmpty()) {
            return emptyList()
        }
        return try {
            Json.decodeFromString<List<String>>(rawValue)
        } catch (_: Exception) {
            sharedPreferences.edit {
                remove(type)
            }
            emptyList()
        }
    }

    private fun save() {
        sharedPreferences.edit {
            putString(type, Json.encodeToString<List<String>>(map.keys.toList()))
        }
    }

    fun insert(item: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            map.putLast(item, true)
        } else {
            // LinkedHashMap's encounter order is not affected when `put` an existing key
            if (map.containsKey(item)) {
                map.remove(item)
            }
            map.put(item, true)
        }
        save()
    }

    private fun savePinned() {
        sharedPreferences.edit {
            putString(pinnedKey, Json.encodeToString<List<String>>(pinned.toList()))
        }
    }

    /** Put the given entries at the head of the recent page; only the first run seeds them. */
    fun seedPinned(items: List<String>) {
        if (sharedPreferences.getBoolean(seededKey, false)) return
        sharedPreferences.edit { putBoolean(seededKey, true) }
        val fresh = items.filter { it.isNotEmpty() }.distinct()
        if (fresh.isEmpty()) return
        pinned.clear()
        pinned.addAll(fresh)
        savePinned()
    }

    /** Manual removal from the recent page; a pinned entry stays gone until it is seeded again. */
    fun remove(item: String) {
        val wasPinned = pinned.remove(item)
        val wasRecent = map.remove(item) != null
        if (!wasPinned && !wasRecent) return
        save()
        if (wasPinned) savePinned()
    }

    fun migrate(): List<String>? {
        val dir = FcitxApplication.getInstance().directBootAwareContext.filesDir.resolve(DIR_NAME)
        val file = dir.resolve(type)
        if (file.exists()) {
            try {
                val lines = file.readLines()
                // save to sharedPreferences before deleting old file
                sharedPreferences.edit {
                    putString(type, Json.encodeToString<List<String>>(lines))
                }
                file.delete()
                if (dir.list()?.isEmpty() == true) {
                    dir.delete()
                }
                return lines
            } catch (e: Exception) {
                Timber.w("Failed to migrate RecentlyUsed(type=$type)")
                Timber.w(e)
                return null
            }
        }
        return null
    }
}