// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.data.correction.NeighborCorrection

/** These visible controls have their own stores, outside AppPrefs' managed providers. */
internal object BackupTypingControls {
    const val STORE = "typing-controls"
    private const val HOURS = "clipboard_hours"
    private const val NEXT = "next_word"
    private const val NEIGHBOR = "neighbor"
    private const val FILTER = "filter"
    private const val DENSITY = "density"
    private val bool = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)
    val rules = mapOf(
        HOURS to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, predicate = {
            it as Int in ClipboardManager.RETENTION_HOUR_OPTIONS
        }),
        TypingPreferences.EMOJI_RECOMMEND to bool,
        NEXT to bool, NEIGHBOR to bool, FILTER to bool,
        DENSITY to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            choices = CandidateChipDensity.entries.map { it.prefValue }.toSet())
    )

    fun capture(context: Context): Map<String, Any> {
        val density = context.getSharedPreferences(CandidateChipDensity.PREF_FILE, Context.MODE_PRIVATE)
        return mapOf(
            HOURS to ClipboardManager.retentionHours().takeIf { it in ClipboardManager.RETENTION_HOUR_OPTIONS }
                .let { it ?: ClipboardManager.DEFAULT_RETENTION_HOURS },
            TypingPreferences.EMOJI_RECOMMEND to TypingPreferences.emojiRecommendEnabled(context),
            NEXT to NineKeyPrefs.nextWordPrediction(context),
            NEIGHBOR to NeighborCorrection.enabled(context),
            FILTER to PreferenceManager.getDefaultSharedPreferences(context).getBoolean(TypingPreferences.FILTER_KEY, true),
            DENSITY to CandidateChipDensity.fromRaw(density.getString(CandidateChipDensity.PREF_KEY, null)).prefValue
        )
    }

    fun read(backup: InspectedBackup): Map<String, Any> {
        if (backup.manifest.entries.none { it.root == BackupRoot.PREFERENCES }) return emptyMap()
        return BackupPreferenceRules.decode(AndroidToolbarSettingsRestore.readPayload(backup),
            mapOf(STORE to rules), skipUnknown = true)[STORE].orEmpty()
    }

    fun hasClipboard(values: Map<String, Any>) = HOURS in values
    fun hasInput(values: Map<String, Any>) = values.keys.any { it != HOURS }

    fun applyClipboard(values: Map<String, Any>) {
        (values[HOURS] as? Int)?.let(ClipboardManager::writeRetentionHours)
    }

    fun applyInput(
        context: Context,
        values: Map<String, Any>,
        applyEmoji: (Boolean) -> Unit,
        applyFilter: (Boolean) -> Unit,
    ) {
        (values[TypingPreferences.EMOJI_RECOMMEND] as? Boolean)?.let {
            applyEmoji(it)
        }
        (values[NEXT] as? Boolean)?.let { NineKeyPrefs.setNextWordPrediction(context, it) }
        (values[NEIGHBOR] as? Boolean)?.let { NeighborCorrection.setEnabled(context, it) }
        (values[FILTER] as? Boolean)?.let {
            PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(TypingPreferences.FILTER_KEY, it).apply()
            applyFilter(it)
        }
        (values[DENSITY] as? String)?.let {
            context.getSharedPreferences(CandidateChipDensity.PREF_FILE, Context.MODE_PRIVATE)
                .edit().putString(CandidateChipDensity.PREF_KEY, it).apply()
        }
    }
}
