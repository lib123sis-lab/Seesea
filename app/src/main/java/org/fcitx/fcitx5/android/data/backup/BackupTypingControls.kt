// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import android.content.Context
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity

/** These visible controls have their own stores, outside AppPrefs' managed providers. */
internal object BackupTypingControls {
    const val STORE = "typing-controls"
    private const val HOURS = "clipboard_hours"
    private const val NEIGHBOR = "neighbor"
    private const val FILTER = "filter"
    private const val DENSITY = "density"
    private val bool = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)
    val rules = mapOf(
        HOURS to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, predicate = {
            it as Int in org.fcitx.fcitx5.android.data.clipboard.retentionHourOptions
        }),
        TypingPreferences.EMOJI_RECOMMEND to bool,
        NEIGHBOR to bool, FILTER to bool,
        CorrectionPolicy.NEAR to bool, CorrectionPolicy.SPELL to bool,
        CorrectionPolicy.MODE to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER,
            predicate = { it as Int in 0..2 }),
        CorrectionPolicy.CUSTOM to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER,
            predicate = { it as Int in 0..CorrectionPolicy.ALL }),
        DENSITY to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            choices = CandidateChipDensity.entries.map { it.prefValue }.toSet())
    )

    fun capture(context: Context): Map<String, Any> {
        val density = context.getSharedPreferences(CandidateChipDensity.PREF_FILE, Context.MODE_PRIVATE)
        val p = CorrectionPolicy.prefs(context)
        return mapOf(
            CorrectionPolicy.NEAR to p.getBoolean(CorrectionPolicy.NEAR,true),
            CorrectionPolicy.SPELL to p.getBoolean(CorrectionPolicy.SPELL,true),
            CorrectionPolicy.MODE to p.getInt(CorrectionPolicy.MODE,1),
            CorrectionPolicy.CUSTOM to p.getInt(CorrectionPolicy.CUSTOM,CorrectionPolicy.automaticMask(context)),
            HOURS to ClipboardManager.retentionHours().takeIf { it in ClipboardManager.RETENTION_HOUR_OPTIONS }
                .let { it ?: ClipboardManager.DEFAULT_RETENTION_HOURS },
            TypingPreferences.EMOJI_RECOMMEND to TypingPreferences.emojiRecommendEnabled(context),
            // Older readers expect a master flag. Only report off if every mode is off.
            NEIGHBOR to (p.getBoolean(CorrectionPolicy.NEAR, true) ||
                p.getBoolean(CorrectionPolicy.SPELL, true) || p.getInt(CorrectionPolicy.MODE, 1) != 0),
            FILTER to PreferenceManager.getDefaultSharedPreferences(context).getBoolean(TypingPreferences.FILTER_KEY, true),
            DENSITY to CandidateChipDensity.fromRaw(density.getString(CandidateChipDensity.PREF_KEY, null)).prefValue
        )
    }

    val inputRules = rules - HOURS
    val clipboardRules = rules.filterKeys { it == HOURS }

    fun hasInput(values: Map<String, Any>) = values.keys.any { it in inputRules }

    fun applyClipboard(values: Map<String, Any>) {
        (values[HOURS] as? Int)?.let(ClipboardManager::writeRetentionHours)
    }

    /** Map the portable controls to their real stores before any preference is edited. */
    fun inputWrites(values: Map<String, Any>): Map<String, Map<String, Any>> = buildMap {
        if (!hasInput(values)) return@buildMap
        values[TypingPreferences.EMOJI_RECOMMEND]?.let {
            put(TypingPreferences.STORE, mapOf(TypingPreferences.EMOJI_RECOMMEND to it))
        }
        values[FILTER]?.let { put("default", mapOf(TypingPreferences.FILTER_KEY to it)) }
        values[DENSITY]?.let { put(CandidateChipDensity.PREF_FILE, mapOf(CandidateChipDensity.PREF_KEY to it)) }
        val correction = values.filterKeys { it in setOf(CorrectionPolicy.NEAR, CorrectionPolicy.SPELL,
            CorrectionPolicy.MODE, CorrectionPolicy.CUSTOM) }.toMutableMap()
        val master = values[NEIGHBOR] as? Boolean
        if (master != null && (!master || correction.keys.none { it != CorrectionPolicy.CUSTOM })) {
            correction[CorrectionPolicy.NEAR] = master
            correction[CorrectionPolicy.SPELL] = master
            correction[CorrectionPolicy.MODE] = if (master) 1 else 0
        }
        if (correction.isNotEmpty()) put(CorrectionPolicy.PREFS, get(CorrectionPolicy.PREFS).orEmpty() + correction)
    }

    fun notifyInput(values: Map<String, Any>, applyEmoji: (Boolean) -> Unit, applyFilter: (Boolean) -> Unit) {
        (values[TypingPreferences.EMOJI_RECOMMEND] as? Boolean)?.let(applyEmoji)
        (values[FILTER] as? Boolean)?.let(applyFilter)
    }
}
