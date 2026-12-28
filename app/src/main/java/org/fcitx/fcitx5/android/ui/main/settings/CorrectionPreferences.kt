// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.ui.main.settings.widgets.settingsSwitch
import androidx.preference.CheckBoxPreference
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy as Policy
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import androidx.preference.PreferenceScreen

private val modeLabels = listOf(R.string.typo_off, R.string.typo_auto, R.string.typo_custom)

/** The correction group shares the Suggestions screen, but owns only CorrectionPolicy values. */
internal class CorrectionPreferences(screen: PreferenceScreen, openSounds: () -> Unit) {
    private val ctx = screen.context
    private val prefs = Policy.prefs(ctx)
    private val category = PreferenceCategory(ctx).apply {
        setTitle(R.string.v2_typo)
        isIconSpaceReserved = false
    }

    init {
        screen.addPreference(category)
    }

    private fun toggle(id: String, label: Int, hint: Int) =
        ctx.settingsSwitch(id, label, prefs.getBoolean(id, true)) { enabled ->
            prefs.edit().putBoolean(id, enabled).apply()
            true
        }.apply {
            setSummary(hint)
            widgetLayoutResource = R.layout.preference_widget_seesea_switch
            category.addPreference(this)
        }

    private val near = toggle(Policy.NEAR, R.string.typo_near, R.string.typo_near_hint)
    private val spelling = toggle(Policy.SPELL, R.string.typo_spelling, R.string.typo_spelling_hint)
    private val sounds = Preference(ctx).apply {
        key = Policy.MODE
        isPersistent = false
        isIconSpaceReserved = false
        setTitle(R.string.typo_sounds)
        setOnPreferenceClickListener { openSounds(); true }
        category.addPreference(this)
    }

    init {
        category.addPreference(Preference(ctx).apply {
            isPersistent = false
            isIconSpaceReserved = false
            setTitle(R.string.typo_reset)
            setOnPreferenceClickListener {
                prefs.edit().also(Policy::reset).apply()
                refresh()
                true
            }
        })
        refresh()
    }

    fun refresh() {
        near.isChecked = prefs.getBoolean(Policy.NEAR, true)
        spelling.isChecked = prefs.getBoolean(Policy.SPELL, true)
        sounds.setSummary(modeLabels[prefs.getInt(Policy.MODE, 1).coerceIn(modeLabels.indices)])
    }
}

class FuzzySoundsFragment : PaddingPreferenceFragment() {
    private val prefs get() = Policy.prefs(requireContext())
    private fun <T : Preference> add(row: T): T {
        row.isPersistent = false
        row.isIconSpaceReserved = false
        row.isSingleLineTitle = false
        preferenceScreen.addPreference(row)
        return row
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx)
        val checks = mutableListOf<CheckBoxPreference>()
        val custom = mutableListOf<Preference>()
        fun show(mode: Int) {
            checks.forEachIndexed { i, row -> row.isChecked = mode == i }
            custom.forEach { it.isVisible = mode == 2 }
        }
        modeLabels.forEachIndexed { i, name ->
            checks += add(CheckBoxPreference(ctx).apply {
                setTitle(name)
                if (i == 1) setSummary(R.string.typo_auto_hint)
                setOnPreferenceChangeListener { _, _ ->
                    val change = prefs.edit().putInt(Policy.MODE,i)
                    if (i == 2 && !prefs.contains(Policy.CUSTOM)) change.putInt(Policy.CUSTOM,Policy.automaticMask(ctx))
                    change.apply()
                    show(i)
                    false
                }
            })
        }
        for ((label, pairs) in listOf(R.string.typo_initials to Policy.initials,R.string.typo_finals to Policy.finals)) {
            custom += add(PreferenceCategory(ctx).apply { setTitle(label) })
            for (pair in pairs) {
                val bit = 1 shl Policy.pairs.indexOf(pair)
                fun mask() = prefs.getInt(Policy.CUSTOM,Policy.automaticMask(ctx))
                custom += add(SwitchPreferenceCompat(ctx).apply {
                    title = pair.lowercase().replace("_"," ↔ ")
                    isChecked = mask() and bit != 0
                    widgetLayoutResource = R.layout.preference_widget_seesea_switch
                    setOnPreferenceChangeListener { _, checked ->
                        prefs.edit().putInt(Policy.CUSTOM,if (checked == true) mask() or bit else mask() and bit.inv()).apply()
                        true
                    }
                })
            }
        }
        show(prefs.getInt(Policy.MODE,1))
    }
}
