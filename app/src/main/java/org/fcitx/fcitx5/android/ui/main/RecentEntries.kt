// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Context

/**
 * P4: the home page keeps a short, ordered list of the shortcuts the user actually opened.
 *
 * The ordering rule is a pure function so it can be tested on the JVM without a device; the
 * SharedPreferences store is the only Android-facing part. A blank id never enters the list and
 * duplicates move to the front instead of accumulating.
 */
internal object RecentEntries {

    const val LIMIT = 4

    private const val PREFS = "main-recent-shortcuts"
    private const val KEY = "order"

    fun insert(existing: List<String>, id: String, limit: Int = LIMIT): List<String> {
        if (limit <= 0) return emptyList()
        if (id.isBlank()) return existing.filter { it.isNotBlank() }.distinct().take(limit)
        val ordered = ArrayList<String>(limit)
        ordered.add(id)
        for (entry in existing) {
            if (entry.isBlank() || entry == id || entry in ordered) continue
            ordered.add(entry)
            if (ordered.size == limit) break
        }
        return ordered
    }

    fun load(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.split(',')
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    fun record(context: Context, id: String) {
        if (id.isBlank()) return
        val updated = insert(load(context), id)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, updated.joinToString(","))
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
