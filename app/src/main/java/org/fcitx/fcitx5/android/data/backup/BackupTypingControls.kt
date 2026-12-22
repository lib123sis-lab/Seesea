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
        CorrectionPolicy.prefs(context).edit().apply {
            if (values[NEIGHBOR] == true && CorrectionPolicy.NEAR !in values &&
                CorrectionPolicy.SPELL !in values && CorrectionPolicy.MODE !in values) {
                putBoolean(CorrectionPolicy.NEAR, true).putBoolean(CorrectionPolicy.SPELL, true)
                    .putInt(CorrectionPolicy.MODE, 1)
            }
            for (key in listOf(CorrectionPolicy.NEAR, CorrectionPolicy.SPELL))
                (values[key] as? Boolean)?.let { putBoolean(key,it) }
            for (key in listOf(CorrectionPolicy.MODE, CorrectionPolicy.CUSTOM))
                (values[key] as? Int)?.let { putInt(key,it) }
            if (values[NEIGHBOR] == false) CorrectionPolicy.disableAll(this)
        }.apply()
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
