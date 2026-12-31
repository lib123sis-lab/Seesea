// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardRetention
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences

/** These visible controls have their own stores, outside AppPrefs' managed providers. */
internal object BackupTypingControls {
    const val STORE = "typing-controls"
    private const val HOURS = "clipboard_hours"
    private const val NEIGHBOR = "neighbor"
    private const val FILTER = "filter"
    // Upgraded installations can still inherit nine-key fuzzy matching separately.
    internal const val INHERIT_NINE = "inherit-nine-key-fuzzy"
    private val bool = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)
    val rules = mapOf(
        HOURS to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER, predicate = {
            ClipboardRetention.fromBackup(it as Int) != null
        }),
        TypingPreferences.EMOJI_RECOMMEND to bool,
        NEIGHBOR to bool, FILTER to bool, INHERIT_NINE to bool,
        CorrectionPolicy.NEAR to bool, CorrectionPolicy.SPELL to bool,
        CorrectionPolicy.MODE to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER,
            predicate = { it as Int in 0..2 }),
        CorrectionPolicy.CUSTOM to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.INTEGER,
            predicate = { it as Int in 0..CorrectionPolicy.ALL })
    )

    fun capture(context: Context): Map<String, Any> {
        val p = CorrectionPolicy.prefs(context)
        val policy = CorrectionPolicy.resolve(p)
        val captured = mapOf(
            CorrectionPolicy.NEAR to policy.near,
            CorrectionPolicy.SPELL to policy.spelling,
            CorrectionPolicy.MODE to p.getInt(CorrectionPolicy.MODE,1),
            CorrectionPolicy.CUSTOM to p.getInt(CorrectionPolicy.CUSTOM,CorrectionPolicy.automaticMask(context)),
            HOURS to ClipboardManager.retentionHours(),
            TypingPreferences.EMOJI_RECOMMEND to TypingPreferences.emojiRecommendEnabled(context),
            // Older readers expect a master flag. Only report off if every mode is off.
            NEIGHBOR to (policy.active || p.getInt(CorrectionPolicy.MODE, 1) != 0),
            FILTER to PreferenceManager.getDefaultSharedPreferences(context).getBoolean(TypingPreferences.FILTER_KEY, true)
        )
        return if (p.contains(CorrectionPolicy.MODE)) captured
            else captured - CorrectionPolicy.MODE + (INHERIT_NINE to true)
    }

    val inputRules = rules - HOURS
    val clipboardRules = rules.filterKeys { it == HOURS }

    fun hasInput(values: Map<String, Any>) = values.keys.any { it in inputRules }

    internal fun restoredHours(values: Map<String, Any>): Int? =
        (values[HOURS] as? Int)?.let(ClipboardRetention::fromBackup)

    fun applyClipboard(values: Map<String, Any>) {
        restoredHours(values)?.let(ClipboardManager::writeRetentionHours)
    }

    /** Map the portable controls to their real stores before any preference is edited. */
    fun inputWrites(values: Map<String, Any>): Map<String, Map<String, Any?>> = buildMap {
        if (!hasInput(values)) return@buildMap
        values[TypingPreferences.EMOJI_RECOMMEND]?.let {
            put(TypingPreferences.STORE, mapOf(TypingPreferences.EMOJI_RECOMMEND to it))
        }
        values[FILTER]?.let { put("default", mapOf(TypingPreferences.FILTER_KEY to it)) }
        val correction = mutableMapOf<String, Any?>()
        for (key in listOf(CorrectionPolicy.NEAR, CorrectionPolicy.SPELL, CorrectionPolicy.MODE, CorrectionPolicy.CUSTOM))
            values[key]?.let { correction[key] = it }
        val master = values[NEIGHBOR] as? Boolean
        if (master != null && (!master || correction.keys.none { it != CorrectionPolicy.CUSTOM })) {
            correction[CorrectionPolicy.NEAR] = master
            correction[CorrectionPolicy.SPELL] = master
            correction[CorrectionPolicy.MODE] = if (master) 1 else 0
        }
        if (values[INHERIT_NINE] == true && CorrectionPolicy.MODE !in values && master != false)
            correction[CorrectionPolicy.MODE] = null
        if (correction.isNotEmpty()) put(CorrectionPolicy.PREFS, get(CorrectionPolicy.PREFS).orEmpty() + correction)
    }

    fun notifyInput(values: Map<String, Any>, applyEmoji: (Boolean) -> Unit, applyFilter: (Boolean) -> Unit) {
        (values[TypingPreferences.EMOJI_RECOMMEND] as? Boolean)?.let(applyEmoji)
        (values[FILTER] as? Boolean)?.let(applyFilter)
    }
}
