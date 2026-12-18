// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.theme.ManagedThemePreferenceUi
import org.fcitx.fcitx5.android.ui.common.ThemeSelectPreference
import org.fcitx.fcitx5.android.ui.main.modified.MySwitchPreference

/** Build platform controls from preference descriptions without storing UI objects in data. */
internal fun ManagedPreferenceProvider.renderPreferences(screen: PreferenceScreen) {
    val context = screen.context
    managedPreferencesUi.forEach { item ->
        if (!item.isVisible()) return@forEach
        screen.addPreference(createPreference(context, item).apply { isEnabled = item.isEnabled() })
    }
}

private fun <T : Any> createList(context: Context, item: ManagedPreferenceUi.StringList<T>) =
    ListPreference(context).apply {
        key = item.key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        entryValues = item.entryValues.map { item.codec.encode(it) }.toTypedArray()
        summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        setDefaultValue(item.codec.encode(item.defaultValue))
        setTitle(item.title)
        entries = item.entryLabels.map { context.getString(it) }.toTypedArray()
        setDialogTitle(item.title)
    }

private fun createPreference(context: Context, item: ManagedPreferenceUi<*>): Preference = when (item) {
    is ManagedPreferenceUi.Switch -> MySwitchPreference(context).apply {
        key = item.key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        setDefaultValue(item.defaultValue)
        item.summary?.let { setSummary(it) }
        setTitle(item.title)
    }
    is ManagedPreferenceUi.StringList<*> -> createList(context, item)
    is ManagedPreferenceUi.EditTextInt -> EditTextIntPreference(context).apply {
        key = item.key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        summaryProvider = EditTextIntPreference.SimpleSummaryProvider
        setDefaultValue(item.defaultValue)
        setTitle(item.title)
        setDialogTitle(item.title)
        min = item.min
        max = item.max
        unit = item.unit
    }
    is ManagedPreferenceUi.SeekBarInt -> DialogSeekBarPreference(context).apply {
        key = item.key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        summaryProvider = DialogSeekBarPreference.SimpleSummaryProvider
        item.defaultLabel?.let { defaultLabel = context.getString(it) }
        setDefaultValue(item.defaultValue)
        setTitle(item.title)
        setDialogTitle(item.title)
        min = item.min
        max = item.max
        unit = item.unit
        step = item.step
    }
    is ManagedPreferenceUi.TwinSeekBarInt -> TwinSeekBarPreference(context).apply {
        setTitle(item.title)
        setDialogTitle(item.title)
        label = context.getString(item.label)
        key = item.key
        secondaryLabel = context.getString(item.secondaryLabel)
        secondaryKey = item.secondaryKey
        item.defaultLabel?.let { defaultLabel = context.getString(it) }
        setDefaultValue(item.defaultValue to item.secondaryDefaultValue)
        min = item.min
        max = item.max
        unit = item.unit
        step = item.step
        isIconSpaceReserved = false
        isSingleLineTitle = false
        summaryProvider = TwinSeekBarPreference.SimpleSummaryProvider
    }
    is ManagedThemePreferenceUi -> ThemeSelectPreference(context, item.defaultValue).apply {
        key = item.key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        item.summary?.let { setSummary(it) }
        setTitle(item.title)
    }
    else -> error("Unsupported managed preference: ${item.javaClass.name}")
}
