// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import androidx.preference.CheckBoxPreference
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy as Policy
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.utils.navigateWithAnim

abstract class CorrectionOptions : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true
    protected val prefs get() = Policy.prefs(requireContext())
    protected val labels get() = listOf(R.string.typo_off,R.string.typo_auto,R.string.typo_custom)
    protected fun <T:Preference> add(row: T): T {
        row.isPersistent = false
        row.isIconSpaceReserved = false
        row.isSingleLineTitle = false
        preferenceScreen.addPreference(row)
        return row
    }
}

class CorrectionFragment : CorrectionOptions() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx)
        fun toggle(id: String, label: Int, hint: Int) {
            val row = SwitchPreferenceCompat(ctx).apply {
                key = id
                setTitle(label)
                setSummary(hint)
                isChecked = prefs.getBoolean(id,true)
                widgetLayoutResource = R.layout.preference_widget_seesea_switch
                setOnPreferenceChangeListener { _, v ->
                    prefs.edit().putBoolean(id,v as Boolean).apply()
                    true
                }
            }
            add(row)
        }
        toggle(Policy.NEAR,R.string.typo_near,R.string.typo_near_hint)
        toggle(Policy.SPELL,R.string.typo_spelling,R.string.typo_spelling_hint)
        add(Preference(ctx).apply {
            key = Policy.MODE
            setTitle(R.string.typo_sounds)
            setOnPreferenceClickListener { navigateWithAnim(SettingsRoute.FuzzySounds); true }
        })
        add(Preference(ctx).apply {
            setTitle(R.string.typo_reset)
            setOnPreferenceClickListener {
                prefs.edit().putBoolean(Policy.NEAR,true)
                    .putBoolean(Policy.SPELL,true).putInt(Policy.MODE,1).remove(Policy.CUSTOM).apply()
                refresh()
                true
            }
        })
    }
    private fun refresh() {
        for (id in listOf(Policy.NEAR,Policy.SPELL))
            findPreference<SwitchPreferenceCompat>(id)?.isChecked = prefs.getBoolean(id,true)
        findPreference<Preference>(Policy.MODE)?.setSummary(labels[prefs.getInt(Policy.MODE,1)])
    }
    override fun onResume() { super.onResume(); refresh() }
}

class FuzzySoundsFragment : CorrectionOptions() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx)
        val checks = mutableListOf<CheckBoxPreference>()
        val custom = mutableListOf<Preference>()
        fun show(mode: Int) {
            checks.forEachIndexed { i, row -> row.isChecked = mode == i }
            custom.forEach { it.isVisible = mode == 2 }
        }
        labels.forEachIndexed { i, name ->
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
