/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context

/**
 * Storage keys for the learned fuzzy Pinyin preference (九键「学习式模糊音」).
 *
 * One preference file holds both the user-visible switch and the learned counters. The switch is
 * read by the keyboard path (via [FuzzyPreference]) and the settings page binds to the same key, so
 * there is exactly one source of truth for "learning on/off". The counters live in
 * [KEY_STATE] as tab-separated `pair<TAB>count<TAB>lastUsedAt` lines; they are opaque here and
 * only the ranking package parses them.
 */
object FuzzyLearningPrefs {
    internal const val PREFS = "fuzzy_learning"

    /** Boolean switch; learning stays on by default because it only ever softens a penalty. */
    const val KEY_ENABLED = "enabled"

    /** Learned `pair/count/lastUsedAt` table, written by `FuzzyPreference`. */
    const val KEY_STATE = "pairs"

    const val DEFAULT_ENABLED = true

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, DEFAULT_ENABLED)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun readState(context: Context): String? =
        prefs(context).getString(KEY_STATE, null)

    fun writeState(context: Context, content: String) {
        prefs(context).edit().putString(KEY_STATE, content).apply()
    }

    fun clearState(context: Context) {
        prefs(context).edit().remove(KEY_STATE).apply()
    }
}
