/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin

import android.content.Context
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import timber.log.Timber

/**
 * One-shot production binding for [KbkyFirstCandidate].
 *
 * The repair itself is opt-in user-data editing, so this migration never invents a phrase: it only
 * acts when a `kbky` row already exists in [CustomPhraseManager]. It runs at most once per install
 * (marker in its own preferences file), rewrites nothing else, and leaves the engine reload to the
 * caller so the settings page keeps owning its lifecycle.
 */
internal object KbkyFirstCandidateMigration {
    private const val PREFS = "pinyin-kbky-migration"
    private const val APPLIED = "applied_v1"
    private const val KEY = "kbky"

    fun applied(context: Context): Boolean =
        prefs(context).getBoolean(APPLIED, false)

    /**
     * Pure decision for tests: returns the rewritten rows, or `null` when the stored list must
     * stay byte-for-byte identical (no `kbky` row, or the ranking is already the repaired one).
     */
    fun plan(items: List<PinyinCustomPhrase>): List<PinyinCustomPhrase>? {
        if (items.none { it.key == KEY }) return null
        val repaired = KbkyFirstCandidate.repair(items)
        return if (repaired == items) null else repaired
    }

    /** Applies [plan] once; returns true when phrases were actually rewritten. */
    fun applyOnce(context: Context): Boolean {
        if (applied(context)) return false
        val prefs = prefs(context)
        val permit = try {
            PersonalRestoreWriteGate.APP.openHandle()
        } catch (error: Exception) {
            Timber.w(error, "kbky repair deferred: personal data write unavailable")
            return false
        }
        return try {
            val current = CustomPhraseManager.loadAdmitted(permit)?.toList().orEmpty()
            val planned = plan(current)
            if (planned != null) {
                CustomPhraseManager.saveAdmitted(planned.toTypedArray(), permit)
                Timber.i("kbky first candidate repaired")
            }
            prefs.edit().putBoolean(APPLIED, true).apply()
            planned != null
        } catch (error: Exception) {
            Timber.w(error, "kbky repair skipped")
            false
        } finally {
            permit.close()
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
