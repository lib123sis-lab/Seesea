/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.content.SharedPreferences
import android.util.Log
import timber.log.Timber

/**
 * Single entry point for one-time preference migrations.
 *
 * Historically every feature shipped its own `xxx_migrated_vN` boolean, which made it impossible to
 * tell whether a device had actually completed all migrations. This migrator keeps a single
 * monotonically increasing schema version in shared preferences and runs each step exactly once.
 *
 * Rules:
 *  - Steps are keyed by the schema version they produce (1, 2, ...). A step must be idempotent.
 *  - Steps are executed in ascending order; a failing step keeps the version unchanged so the next
 *    start retries it.
 *  - Existing per-feature flags are adopted (not re-run) so upgrades stay fast.
 */
object PrefsMigrator {
    private const val TAG = "PrefsMigrator"
    const val SCHEMA_KEY = "prefs_schema_version"

    /** Bump when adding a step below. */
    const val CURRENT_SCHEMA = 3


    private val steps: Map<Int, (SharedPreferences) -> Unit> = mapOf(
        1 to { _ -> },
        2 to { sp -> adoptVoiceButtonMigration(sp) },
        3 to { _ -> }, // Legacy pause default is supplied when reading input-tools.
    )

    /** Returns the schema version after running all pending steps. */
    @JvmStatic
    fun run(preferences: SharedPreferences): Int {
        var version = preferences.getInt(SCHEMA_KEY, 0).coerceIn(0, CURRENT_SCHEMA)
        if (version >= CURRENT_SCHEMA) return version
        while (version < CURRENT_SCHEMA) {
            val next = version + 1
            val step = steps[next] ?: break
            try {
                step(preferences)
            } catch (failure: RuntimeException) {
                Log.w(TAG, "Migration $next failed; will retry next start", failure)
                return version
            }
            version = next
            // Persist after every step so a later crash never repeats a completed migration.
            preferences.edit().putInt(SCHEMA_KEY, version).apply()
            Timber.d("Prefs schema migrated to %d", version)
        }
        return version
    }

    /** True when [run] has already reached [CURRENT_SCHEMA] on this device. */
    @JvmStatic
    fun isCurrent(preferences: SharedPreferences): Boolean =
        preferences.getInt(SCHEMA_KEY, 0) >= CURRENT_SCHEMA

    // --- steps ---------------------------------------------------------------------------------


    private fun adoptVoiceButtonMigration(preferences: SharedPreferences) {
        val migrated = preferences.contains("voice_tool_migrated_v1") ||
            preferences.contains("input-tools.voice_tool_migrated")
        if (migrated) {
            preferences.edit().putBoolean("voice_tool_migrated_v1", true).apply()
        }
    }
}
